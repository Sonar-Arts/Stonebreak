// What players do to blocks, and what everybody hears of blocks that changed.
//
// What a client asks for is held to what the server has in the cell, to how far the player reaches, to how long a break takes and to what is in the
// player's inventory. Whatever was refused is undone at his side.
//
// What changed goes out once a tick, by sections of 16 x 16 x 16 blocks in the order in which they were touched first: blocks, then layers of snow,
// then levels of water, then states. A client forgets the state of a cell whose block changes, so no state may come before its block. The one packet
// that does not wait is that of a door.
#pragma once

#include "game/block_state.hpp"
#include "game/halves.hpp"
#include "game/inventory.hpp"
#include "game/net/world.hpp"
#include "game/server/context.hpp"
#include "game/vec.hpp"
#include "game/world/positions.hpp"

#include <array>
#include <cstdint>
#include <deque>
#include <functional>
#include <memory>
#include <optional>
#include <string_view>
#include <utility>
#include <vector>

namespace stonebreak::server {

// The cells of a section that changed in this tick, each once: the last value counts, in the place of the first.
class SectionBatch {
public:
    void add(const Pos& cell, int16_t value);
    size_t size() const { return packed_.size(); }
    bool empty() const { return packed_.empty(); }
    // (place << 16 | value), place = x << 8 | y << 4 | z within the section, as the packets have it.
    const std::vector<int32_t>& packed() const { return packed_; }

    static int32_t place(const Pos& cell) { return static_cast<int32_t>(((cell.x & 15) << 8) | ((cell.y & 15) << 4) | (cell.z & 15)); }

private:
    static constexpr size_t kIndexed = 16;  // from here on repeated cells are looked up

    std::vector<int32_t> packed_;
    std::unique_ptr<std::array<uint16_t, 4096>> at_;  // by place: where it is in packed_, and one; 0: nowhere
};

class BlockHandler {
public:
    static constexpr float MAX_REACH = 8.0f;                         // from the feet to the middle of the block
    static constexpr int64_t MINING_HIT_INTERVAL_NS = 250'000'000;   // between the sounds of somebody mining
    static constexpr int32_t RETRY_TTL_TICKS = 100;                  // how long an edit waits for its cube
    static constexpr int64_t BREAK_TOLERANCE_NS = 100'000'000;       // so much earlier than it can be a break may be done
    static constexpr int32_t MAX_DEFERRED_BREAKS = 4;                // that wait, of one player
    static constexpr int32_t MAX_SIM_EDITS_PER_TICK = 2048;          // what the world does by itself; of more the whole cubes are sent again

    explicit BlockHandler(Context& ctx) : ctx_(ctx) {}
    BlockHandler(const BlockHandler&) = delete;
    BlockHandler& operator=(const BlockHandler&) = delete;

    void on_session_end();
    // What using a bed does. Nothing set: nothing.
    void set_bed_use(std::function<void(const PlayerRef&, const Pos&)> use) { bed_use_ = std::move(use); }

    // ---- From clients. `received_ns`: when the packet came.
    void handle_block_change(const PlayerRef& sp, const net::BlockChangeC2S& c, int64_t received_ns);
    void handle_break_start(const PlayerRef& sp, const net::BlockBreakStartC2S& s, int64_t received_ns);
    void handle_snow_layer(const PlayerRef& sp, const net::SnowLayerC2S& s);
    void handle_block_toggle(const PlayerRef& sp, const net::BlockToggleC2S& t);
    // For somebody who may not do that now: undoes it at his side.
    void refuse_change(Player& sp, const net::BlockChangeC2S& c);
    void refuse_snow_layer(Player& sp, const net::SnowLayerC2S& s);

    // ---- From the world.
    // All that LevelListener::happened tells (SBG_HAPPENED_*), and LevelListener::state_changed.
    void happened(int32_t what, const Pos& at, int32_t value);
    void state_changed(const Pos& at) { queue_state_echo(at); }

    void on_server_block_change(const Pos& p, int32_t block);
    void on_server_snow_change(const Pos& p, int32_t layers);
    void on_server_water_change(const Pos& p, int32_t value);
    // Everybody gets the cell's state after the blocks of this tick, as it is by then.
    void queue_state_echo(const Pos& p);

    void tick() { tick(ctx_.now()); }
    void tick(int64_t now_ns);

    // ---- The rules, for others and for tests.
    static bool in_reach(const Player& sp, const Pos& p);  // never before he has said where he is
    // Whether the client saw another block there than the server has. Nothing is an edit's `was` of air: then it does not say.
    static bool conflicts(const Content& content, const net::BlockChangeC2S& c, int32_t incoming, int32_t there);
    static std::optional<net::SoundEventS2C> edit_sound(const Content& content, const Pos& p, int32_t incoming, int32_t before);
    static bool makes_mining_hits(const Content& content, int32_t block);

private:
    // What a placement took out of the inventory, to give exactly that back.
    struct Debit {
        enum What { NOTHING, AN_ITEM, A_POUR };  // a pour: one bucket of water is empty now
        What what = NOTHING;
        int32_t item = 0;
        Text state;
    };
    // An edit whose cube is not there yet.
    struct PendingEdit {
        PlayerRef sp;
        net::BlockChangeC2S change;
        Debit debit;
        int64_t received_ns = 0;
        bool timed = false;  // that it is a break that took long enough is known
        int32_t ticks_left = RETRY_TTL_TICKS;
    };
    // A break that came before the block can be broken: it is done when it can.
    struct DeferredBreak {
        PlayerRef sp;
        net::BlockChangeC2S change;
        int64_t due_ns = 0;
    };
    enum class BreakTiming { GO, WAIT, REFUSE };
    using Sections = LinkedMap<Pos, SectionBatch>;  // by the numbers of their blocks divided by 16

    static constexpr std::string_view kWaterBucket = "sb_wooden_bucket_water", kEmptyBucket = "sb_wooden_bucket_empty";

    World& world() const { return ctx_.world(); }
    const Content& content() const { return ctx_.content(); }
    const BlockNumbers& blocks() const { return content().blocks; }
    static Vec3d middle(const Pos& p) { return {static_cast<double>(p.x) + 0.5, static_cast<double>(p.y) + 0.5, static_cast<double>(p.z) + 0.5}; }

    // ---- blocks.cpp
    bool valid(const Player& sp, const net::BlockChangeC2S& c) const;
    bool conflicts_with_cell(const net::BlockChangeC2S& c, int32_t incoming, int32_t there) const;
    bool holds(const Pos& p, const sbg_half& halves) const;
    std::optional<sbg_half> halves_at(const Pos& p) const;
    bool apply(const Pos& p, int32_t block);
    void handle_half_edit(const PlayerRef& sp, const net::BlockChangeC2S& c, const halves::Edit& edit, int64_t received_ns);
    void apply_half_edit(Player& sp, const net::BlockChangeC2S& c, const halves::Edit& edit, const Debit& debit);
    void complete_edit(Player& sp, const net::BlockChangeC2S& c, int32_t incoming, int32_t before, const Text& before_state, bool scoop, const Debit& debit);
    void emit_edit_noise(const Player& sp, const Pos& p, int32_t incoming, int32_t before) const;
    void send_revert(Player& sp, const Pos& p) const;
    void send_snow_revert(Player& sp, const Pos& p) const;

    // ---- block_placing.cpp: what an edit that was taken leads to, and what it costs
    bool apply_accepted(Player& sp, const net::BlockChangeC2S& c, int32_t incoming, int32_t before, const Text& before_state, const Debit& debit);
    void empty_container(const Player& sp, const Pos& p, int32_t before, const Text& before_state) const;  // of a block that is no longer there
    bool settle(Player& sp, const net::BlockChangeC2S& c, int32_t incoming, int32_t before, const Debit& debit);
    void drop_stalagmites(const Pos& p, bool was_one);
    // What a broken block leaves, toward who broke it and by what he holds.
    void leave_drops(const Player& sp, const Pos& p, int32_t block, const Text& state) const;
    bool is_scoop(const Pos& p, int32_t incoming, int32_t before) const;
    std::optional<Debit> debit_for_placement(Player& sp, int32_t incoming) const;  // nothing: he does not have it
    std::optional<Debit> take_one(Player& sp, int32_t item) const;
    std::optional<Debit> take_item_or_block(Player& sp, int32_t item, int32_t block) const;
    void refund(Player& sp, const Debit& debit) const;
    bool is_bucket(const ItemStack& s, bool water) const;
    int32_t find_bucket(const Player& sp, bool water) const;  // negative: he has none
    bool convert_one_bucket(Player& sp, int32_t slot, std::string_view to) const;
    bool fill_bucket(Player& sp, int32_t slot) const { return convert_one_bucket(sp, slot, kWaterBucket); }
    bool empty_bucket(Player& sp, int32_t slot) const { return convert_one_bucket(sp, slot, kEmptyBucket); }
    void sync_inventory(Player& sp) const;

    // ---- block_breaking.cpp: how long it takes
    BreakTiming time_break(const PlayerRef& sp, const net::BlockChangeC2S& c, int32_t incoming, int32_t before, int64_t received_ns);
    int32_t deferred_breaks_of(const Player& sp) const;
    void drain_deferred_breaks(int64_t now_ns);
    void emit_mining_hits(int64_t now_ns) const;
    bool untimed(const Player& sp) const;

    // ---- block_toggles.cpp: a block that is used
    void cook_on_campfire(Player& sp, const Pos& p) const;
    void use_meat_rack(Player& sp, const Pos& p) const;
    void grow_stalagmite(Player& sp, const Pos& p);
    void toggle_door(const Pos& p) const;

    // ---- block_queues.cpp: what waits, and what goes out
    void drain_retries();
    void queue_outgoing(const Pos& p, int32_t block);
    static SectionBatch& batch(Sections& sections, const Pos& p);
    void flush_blocks();
    void flush_meta(Sections& sections, int8_t kind) const;
    void flush_states();
    void send_to_holders(const Pos& section, const Packet& packet) const;
    void send_state_echo(const Pos& p, const std::string& state) const;

    Context& ctx_;
    std::function<void(const PlayerRef&, const Pos&)> bed_use_;

    Sections pending_;
    Sections pending_snow_;
    Sections pending_water_;
    LinkedSet<Pos> pending_states_;
    std::deque<PendingEdit> retries_;
    std::deque<DeferredBreak> deferred_;
    int32_t sim_edits_ = 0;
};

}  // namespace stonebreak::server
