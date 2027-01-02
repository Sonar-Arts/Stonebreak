// Clicks on the slots of an open screen: a chest's, a furnace's, or the player's own.
//
// Each is done again here, with what the server holds: his inventory with its cursor, and what lies in the block. So two players at one chest cannot
// both take the same, nobody writes what a furnace has made, and only what burns or smelts gets into one. Whoever asks is answered with a sync of his
// inventory in any case; when his click was refused, and when it has a number, also with what is in the block.
#pragma once

#include "game/containers/holders.hpp"
#include "game/containers/smelter.hpp"
#include "game/net/player.hpp"
#include "game/server/context.hpp"
#include "game/server/player_inventory.hpp"
#include "game/world/positions.hpp"

#include <cstdint>
#include <functional>
#include <memory>

namespace stonebreak::server {

// The rules of a click, without a world.
class SlotClick {
public:
    // What is in the block of the click; null: it is not there, or he does not reach it. Only asked when it matters.
    using Block = std::function<std::shared_ptr<Holder>()>;

    SlotClick(const Content& content, PlayerInventory& inventory, const net::ContainerActionC2S& action, Block block, const Smelter* smelter)
        : content_(content), inventory_(inventory), a_(action), block_(std::move(block)), smelter_(smelter) {}

    // Whether such a click can be at all. It changes nothing.
    bool allowed() const;
    // Does it; false: it does not fit what is there, and nothing was changed. Not for DEPOSIT_CARRIED and DROP_CARRIED, which are about the world.
    bool act();

private:
    // One slot, wherever it is.
    class Slot {
    public:
        enum Kind { NONE, OWN, WORN, BLOCK };

        Slot() = default;
        Slot(PlayerInventory& inventory, Kind kind, int32_t at) : inventory_(&inventory), kind_(kind), at_(at) {}
        Slot(std::shared_ptr<Holder> block, int32_t at) : block_(std::move(block)), kind_(BLOCK), at_(at) {}

        explicit operator bool() const { return kind_ != NONE; }
        ItemStack get() const;
        void set(ItemStack stack);      // another stack
        void set_count(int32_t count);  // of the one that is there; 0 empties it

    private:
        PlayerInventory* inventory_ = nullptr;
        std::shared_ptr<Holder> block_;
        Kind kind_ = NONE;
        int32_t at_ = 0;
    };

    Slot slot(int8_t region, int32_t at) const;
    bool furnace_takes() const;
    int32_t most(const ItemStack& s) const { return stacks::most(content_, s.item); }
    bool same(const ItemStack& a, const ItemStack& b) const { return !a.empty() && !b.empty() && stacks::same(content_, a, b); }
    bool stacks_on(const ItemStack& s, const ItemStack& more) const { return same(s, more) && s.count < most(s); }
    void carry(int32_t more);  // so many more on the cursor, or fewer

    bool take_all(Slot& s);
    bool put_all(Slot& s);
    bool merge(Slot& s);
    bool swap(Slot& s, Slot& origin);
    bool split_half(Slot& s);
    bool take_one(Slot& s);
    bool drop_one(Slot& s);
    bool quick_move(Slot& s);
    bool gather();
    bool sort();
    void sort(int32_t from, int32_t to);
    int32_t add_between(const ItemStack& stack, int32_t from, int32_t to);

    const Content& content_;
    PlayerInventory& inventory_;
    const net::ContainerActionC2S& a_;
    Block block_;
    const Smelter* smelter_;
};

class ContainerActions {
public:
    static constexpr double MAX_REACH = 8.0;             // from the feet to the middle of the block
    static constexpr double CONTAINER_VIEW_REACH = 8.0;  // to open its screen

    explicit ContainerActions(Context& ctx) : ctx_(ctx) {}
    ContainerActions(const ContainerActions&) = delete;
    ContainerActions& operator=(const ContainerActions&) = delete;

    // True: it was done, and whoever calls this sends the sync. False: it was refused, and he has been told.
    bool apply(Player& sp, const net::ContainerActionC2S& a);
    // For somebody who may not do that now: nothing changes, and he hears how it is.
    void refuse(Player& sp, const net::ContainerActionC2S& a);

    // A screen opened or closed. A chest's lid is up as long as somebody looks in; a workbench gives back what an older version left in its grid. Only
    // opening needs him to be near.
    void handle_container_view(Player& sp, const net::ContainerViewC2S& view);
    // He is gone, and looks into nothing any more.
    void release_container_views(const Player& sp);

private:
    void record_intent(Player& sp, const net::ContainerActionC2S& a) const;
    bool is_container_cell(const net::ContainerActionC2S& a) const;
    std::shared_ptr<Holder> block_at(const Player& sp, const net::ContainerActionC2S& a) const;
    void echo_container(Player& sp, const net::ContainerActionC2S& a) const;
    bool drop_carried(Player& sp, const net::ContainerActionC2S& a) const;

    Context& ctx_;
};

}  // namespace stonebreak::server
