#include "game/server/crafting.hpp"

#include "game/block_state.hpp"
#include "game/containers/holders.hpp"
#include "game/server/player.hpp"
#include "game/server/player_inventory.hpp"
#include "game/server/players.hpp"

#include <algorithm>
#include <array>
#include <utility>

namespace stonebreak::server {

// What does not fit has to have a place to lie in.
bool CraftingHandler::can_give(const Player& sp) const { return ctx_.has_level() && sp.has_reported_position(); }

void CraftingHandler::handle_craft(Player& sp, const net::CraftC2S& request) {
    net::CraftResultS2C result;
    result.recipe_id = request.recipe_id;
    sbg_craft_done done{};
    const int32_t count = std::min<int32_t>(request.count, SBG_CRAFT_MOST);
    if (count > 0 && can_give(sp) && !sp.is_dead() && ctx_.rules.yes(ctx_.rules.h.craft, sp.player_id(), request.recipe_id.c_str(), count, &done)) {
        result.landings.assign(done.landings, done.landings + std::clamp<int32_t>(done.attempts, 0, SBG_CRAFT_MOST));
    }
    if (const int32_t made = result.made(); made > 0) sp.send(net::StatCreditS2C{net::StatCreditS2C::ITEMS_CRAFTED, made * done.of_each});
    sp.send(sp.inventory_sync());
    sp.send(std::move(result));
}

void CraftingHandler::return_legacy_grid(Player& sp, const Pos& at) {
    if (!can_give(sp)) return;
    World& world = ctx_.world();
    if (world.block_there(at) != ctx_.content().blocks.WORKBENCH) return;
    const Text raw = world.state(at);
    const TextView payload = state::payload(raw ? TextView(*raw) : std::nullopt);
    if (!payload || !payload->starts_with(Grid::prefix(SBG_OLD_WORKBENCH))) return;
    Grid grid(ctx_.content(), SBG_OLD_WORKBENCH, at);
    grid.read(payload);
    if (grid.empty()) return;
    world.set_state(at, std::nullopt);
    for (const ItemStack& s : grid.stacks()) {
        if (!s.empty()) give(sp, s);
    }
    sp.queue_inventory_sync();
}

int32_t CraftingHandler::give(Player& sp, const ItemStack& stack) {
    PlayerInventory& inventory = sp.inventory();
    std::array<int32_t, PlayerInventory::TOTAL_SLOTS> before{};
    for (int32_t i = 0; i < PlayerInventory::TOTAL_SLOTS; i++) before[static_cast<size_t>(i)] = inventory.slot(i).count;
    const int32_t over = stack.count - inventory.add_stack(stack);
    if (over > 0) ctx_.parts.players->spawn_toss_drop(sp, stack.item, over, stack.state);
    for (int32_t i = 0; i < PlayerInventory::TOTAL_SLOTS; i++) {
        if (inventory.slot(i).count > before[static_cast<size_t>(i)]) return i;
    }
    return net::CraftResultS2C::DROPPED;
}

}  // namespace stonebreak::server
