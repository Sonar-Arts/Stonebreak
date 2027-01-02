// What the server knows of one connected player. Made when the connection opens; he is in ctx.players() from his handshake on. Everything here is for the
// thread that ticks.
//
// His inventory, his view of the land and his limits in a fight have headers of their own: player_inventory.hpp, cube_view.hpp, combat.hpp. Include the one
// you use.
#pragma once

#include "game/character/character.hpp"
#include "game/character/looks.hpp"
#include "game/living/entity.hpp"
#include "game/net/player.hpp"
#include "game/saves/records.hpp"
#include "game/server/builds.hpp"
#include "game/server/context.hpp"
#include "game/server/limits.hpp"
#include "game/server/vitals.hpp"
#include "game/vec.hpp"
#include "game/world/positions.hpp"

#include "mason/host/net.hpp"

#include <cstdint>
#include <map>
#include <memory>
#include <optional>
#include <string>
#include <string_view>

namespace stonebreak::server {

class CombatLimiter;
class PlayerCubeView;
class PlayerInventory;

class Player {
public:
    using Connection = std::shared_ptr<mason::host::ServerConnection>;

    // `number` is below 0 until his name is known. Without a connection (tests) nothing is sent and he is not local.
    Player(Context& ctx, Connection connection, int32_t number);
    ~Player();
    Player(const Player&) = delete;
    Player& operator=(const Player&) = delete;

    Context& context() const { return ctx_; }
    const Connection& connection() const { return connection_; }
    bool connected() const { return connection_ != nullptr && connection_->active(); }
    int32_t player_id() const { return id_; }
    void assign_player_id(int32_t id);  // before he is in ctx.players()
    const std::string& username() const { return username_; }
    void set_username(std::string name) { username_ = std::move(name); }
    bool is_local() const { return connection_ != nullptr && connection_->local(); }  // the host: in this process

    // ---- Coming in
    bool handshake_done() const { return handshake_done_; }
    void mark_handshake_done();
    bool handshake_requested() const { return handshake_requested_; }  // one came; what he has may still be read
    void mark_handshake_requested() { handshake_requested_ = true; }
    bool waiting_for_character_creation() const { return waiting_for_creation_; }
    void set_waiting_for_character_creation(bool waiting) { waiting_for_creation_ = waiting; }

    std::optional<std::string> creation_echo;     // his new character, as he is told of it
    std::optional<std::string> saved_text;        // his record as it was read, until it is taken in
    std::string presented_secret;                 // "": none
    std::optional<std::string> client_secret;     // that the server holds for him; none for the host
    std::optional<std::string> join_notice;       // told once, when he is in

    // ---- Where he is, as he last said
    double x() const { return at_.x; }
    double y() const { return at_.y; }
    double z() const { return at_.z; }
    const Vec3d& at() const { return at_; }
    float yaw() const { return yaw_; }
    float pitch() const { return pitch_; }
    int64_t last_state_ns() const { return last_state_; }  // 0: he said nothing yet
    bool has_reported_position() const { return last_state_ != 0; }
    void update_state(double x, double y, double z, float yaw, float pitch);
    // Where he was saved, or where players begin: not a report.
    void seed_transform(double x, double y, double z, float yaw, float pitch);

    bool is_dead() const { return dead_; }
    void set_dead(bool dead);
    // He stands in the world, alive: for whatever has to do with his body. The dead still see.
    bool is_live_in_world() const { return handshake_done_ && last_state_ != 0 && !dead_; }
    bool is_mob_targetable() const { return is_live_in_world(); }

    void set_movement_flags(int16_t flags);
    int16_t movement_flags() const { return flags_; }
    bool is_sprinting() const { return net::player_flags::has(flags_, net::player_flags::SPRINTING); }
    bool is_stealthed() const { return net::player_flags::has(flags_, net::player_flags::STEALTHED); }
    bool is_mining() const { return net::player_flags::has(flags_, net::player_flags::MINING); }
    float movement_loudness() const;
    float stealth_skill() const;  // points
    float quieted(float loudness) const;  // as his skill makes it

    // ---- Seats
    void set_boarded_vehicle(living::Ref boat) { boarded_ = std::move(boat); }
    living::Entity* seated_vehicle() const;  // the boat he sits in; null on foot
    void set_captor(living::Ref captor) { captor_ = std::move(captor); }
    living::Entity* captor() const;  // what holds him against his will; null
    bool is_constrained() const { return captor() != nullptr; }

    // ---- What he sees
    PlayerCubeView& cube_view() { return *cube_view_; }
    static constexpr int32_t MIN_VERTICAL_VIEW = 32, MAX_VERTICAL_VIEW = 512;
    int32_t view_distance_chunks() const { return view_chunks_; }
    int32_t vertical_view_blocks() const { return view_blocks_; }
    void set_view_distance_chunks(int32_t chunks);
    void set_vertical_view_blocks(int32_t blocks);

    // ---- Whether he is still there
    int64_t last_inbound_ns() const { return last_inbound_; }
    void touch_inbound() { last_inbound_ = ctx_.now(); }
    int32_t rtt_ms() const { return rtt_ms_; }
    void mark_keepalive_sent(int64_t nonce, int64_t now);
    bool answer_keepalive(int64_t nonce, int64_t now);  // false: that was not the question

    // ---- What he may do how often. Each asks for one; false: not now.
    bool allow_resync();
    bool allow_drop();
    bool allow_claimed_death();
    bool allow_cube_request(int64_t now) { return cube_requests_.try_take(now); }
    bool allow_chat(int64_t now) { return chat_.try_take(now); }
    bool allow_look_change(int64_t now) { return look_changes_.try_take(now); }
    MovementGuard& movement() { return movement_; }
    CombatLimiter& combat() { return *combat_; }

    void record_hit(int32_t network_id, int64_t now);
    bool hit_recently(int32_t network_id, int64_t now, int64_t window) const { return last_hit_ == network_id && now - last_hit_at_ <= window; }
    int64_t last_shear_nanos() const { return last_shear_; }
    void mark_shear_request(int64_t now) { last_shear_ = now; }

    // ---- His look
    const character::Look& appearance() const;  // the usual one before there is one
    bool appearance_stored() const { return look_stored_; }  // it was ever set: an offer no longer counts
    void set_appearance(character::Look look, bool stored);

    // ---- What he has. The server's copy is the one that counts.
    PlayerInventory& inventory() { return *inventory_; }
    const PlayerInventory& inventory() const { return *inventory_; }
    bool is_inventory_seeded() const { return seeded_; }  // it is his, so it may be saved
    void mark_inventory_seeded() { seeded_ = true; }
    std::optional<int32_t> take_held_item_change();  // what he holds, when the others do not know it yet
    void record_action_seq(int32_t seq);
    net::InventorySyncS2C inventory_sync();  // for one who sends it: it answers whatever was owed
    void request_inventory_resync() { owes_sync_ = true; }
    void queue_inventory_sync() { owes_sync_ = true; }  // one for all that happens until the next flush
    void flush_inventory_resync();

    // Of a furnace or workbench: the last click on its slots that was seen to.
    void record_slot_intent(const Pos& pos, int32_t seq) { slot_intents_[pos] = seq; }
    int32_t slot_intent_ack(const Pos& pos) const;  // 0: none

    // ---- The block he mines
    void start_break(const Pos& pos, int64_t now);
    const std::optional<Pos>& break_target() const { return break_target_; }
    bool is_breaking(const Pos& pos) const { return break_target_ == pos; }
    int64_t break_start_ns() const { return break_start_; }
    void finish_break(int64_t busy_until);  // the next one begins no earlier
    int64_t mining_hit_due_ns() const { return hit_due_; }
    void set_mining_hit_due_ns(int64_t due) { hit_due_ = due; }

    // ---- What he is
    PlayerVitals& vitals() { return vitals_; }
    const PlayerVitals& vitals() const { return vitals_; }
    float health() const { return vitals_.health(); }
    void set_health(float health);  // outright, against what his constitution makes of it
    float compute_max_health() const { return stats_->view().max_health; }

    // Who changes it calls refresh_progression_baseline() after that, and send_progression() when he is to know.
    character::Character& server_stats();
    const character::Character& stats() const { return *stats_; }  // to look at only
    int32_t level() const { return stats_->view().state.level; }
    int32_t score(int32_t which) const { return stats_->view().state.scores[which]; }  // SBG_STRENGTH ...

    // The progress that was last accepted: what is saved, and what a report is held against.
    const std::optional<saves::PlayerRecord>& progression_baseline() const { return baseline_; }
    void accept_baseline(saves::PlayerRecord baseline);
    void refresh_progression_baseline();  // with what the server gave since
    const SpendFloor& spend_floor() const { return floor_; }
    bool respec_window_open() const { return window_open_; }
    void open_respec_window() { window_open_ = true; }
    void commit_spends();
    void record_prefs_ack(int32_t seq) { prefs_ack_ = seq; }
    net::ProgressS2C build_progression() const;
    void send_progression() { send(Packet::of(build_progression())); }

    bool flight_enabled = false;
    bool flying = false;
    bool spectator = false;
    int32_t game_mode = 0;
    bool invincible = false;  // for this session

    // ---- To him
    bool send(const Packet& packet, bool droppable = false);
    template <class T>
        requires(!std::is_same_v<T, Packet>)
    bool send(T packet, bool droppable = false) {
        return send(Packet::of(std::move(packet)), droppable);
    }
    void tell(std::string_view text);  // a line of chat from "Server"
    void disconnect();
    void kick(std::string_view reason);  // closes once he was told. Over net::MAX_REASON units it does not go out, and he stays, as with Java's server

private:
    void seen_changed() { ctx_.seen++; }

    static constexpr int64_t WINDOW_NS = 10'000'000'000;
    static constexpr int32_t MAX_RESYNCS_PER_WINDOW = 32, MAX_DROPS_PER_WINDOW = 20;
    struct Window {  // so many in ten seconds
        int64_t began = 0;
        int32_t count = 0;
        bool take(int64_t now, int32_t most);
    };

    Context& ctx_;
    const Connection connection_;
    int32_t id_;
    std::string username_ = "Player";
    bool handshake_done_ = false, handshake_requested_ = false, waiting_for_creation_ = false;

    Vec3d at_;
    float yaw_ = 0, pitch_ = 0;
    int64_t last_state_ = 0;
    float pace_ = 0;  // along the ground between the last two reports, blocks a second
    int16_t flags_ = 0;
    bool dead_ = false;
    living::Ref boarded_, captor_;

    std::unique_ptr<PlayerCubeView> cube_view_;
    int32_t view_chunks_, view_blocks_;

    int64_t keepalive_sent_ = 0, pending_nonce_ = 0, last_inbound_;
    int32_t rtt_ms_ = 0;

    Window resyncs_, drops_;
    std::optional<int64_t> last_claimed_death_;
    TokenBucket cube_requests_{8192, 1024.0};  // all of the largest view at once
    TokenBucket chat_{8, 1.0};
    TokenBucket look_changes_{8, 2.0};
    MovementGuard movement_;
    std::unique_ptr<CombatLimiter> combat_;
    int32_t last_hit_ = -1;
    int64_t last_hit_at_ = 0, last_shear_ = 0;

    std::optional<character::Look> look_;
    bool look_stored_ = false;

    std::unique_ptr<PlayerInventory> inventory_;
    bool seeded_ = false, owes_sync_ = false;
    std::optional<int32_t> told_held_;
    int32_t last_action_ = 0;
    std::map<Pos, int32_t> slot_intents_;

    std::optional<Pos> break_target_;
    int64_t break_start_ = 0, busy_until_ = 0, hit_due_ = 0;

    PlayerVitals vitals_{20.0f, 20.0f};
    std::unique_ptr<character::Character> stats_;
    std::optional<saves::PlayerRecord> baseline_;
    SpendFloor floor_;
    bool window_open_ = false;
    int32_t prefs_ack_ = 0;
};

// What is saved of him now. Progress the server gave since his last report is taken into his baseline first; what his cursor carries is folded into the
// slots, and he keeps it.
saves::PlayerRecord record_of(Player& player, const std::string& world);

}  // namespace stonebreak::server
