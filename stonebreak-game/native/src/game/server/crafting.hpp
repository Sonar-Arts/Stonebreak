// What players ask to have made. What goes into what, and how well somebody does it, is for the rules to say (sbg_rules_host::craft); this asks them, and
// tells the player what became of it. Without rules every request is refused, and he hears that.
#pragma once

#include "game/inventory.hpp"
#include "game/net/player.hpp"
#include "game/server/context.hpp"
#include "game/world/positions.hpp"

#include <cstdint>

namespace stonebreak::server {

class CraftingHandler {
public:
    explicit CraftingHandler(Context& ctx) : ctx_(ctx) {}
    CraftingHandler(const CraftingHandler&) = delete;
    CraftingHandler& operator=(const CraftingHandler&) = delete;

    void handle_craft(Player& sp, const net::CraftC2S& request);  // always answered

    // Workbenches once held a grid of items, and old worlds still have some in their states: they belong to somebody, so whoever opens one gets them. The
    // caller has seen to it that he is near.
    void return_legacy_grid(Player& sp, const Pos& at);

    // Puts a stack into his slots, and before him what does not fit. Returns the first slot that got some, or CraftResultS2C::DROPPED.
    int32_t give(Player& sp, const ItemStack& stack);

private:
    bool can_give(const Player& sp) const;

    Context& ctx_;
};

}  // namespace stonebreak::server
