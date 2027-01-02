// A click on a block that does something: a door, a bed, a bush with berries, a fire, a rack, soil under a hoe, a stalagmite under a bucket of water.
#include "game/server/blocks.hpp"

#include "game/containers/containers.hpp"
#include "game/server/cubes.hpp"
#include "game/server/player.hpp"
#include "game/server/player_inventory.hpp"
#include "game/server/sounds.hpp"
#include "game/world/plants.hpp"
#include "game/world_rules.hpp"

#include <algorithm>

namespace stonebreak::server {

void BlockHandler::handle_block_toggle(const PlayerRef& player, const net::BlockToggleC2S& t) {
    if (!ctx_.has_level()) return;
    Player& sp = *player;
    World& w = world();
    const BlockNumbers& b = blocks();
    const Pos p{t.x, t.y, t.z};
    if (!w.inside(p.y)) return;
    const int32_t target = w.block_there(p);
    if (!in_reach(sp, p)) {
        if (target == b.LIMESTONE_STALAGMITE) sync_inventory(sp);  // his client has emptied the bucket already
        return;
    }
    if (target == b.LIMESTONE_STALAGMITE) {
        grow_stalagmite(sp, p);
        return;
    }
    const int32_t held = sp.inventory().held_item_id();
    const bool hoe = held == content().items.WOODEN_HOE || held == content().items.STONE_HOE;
    if (hoe && target != b.AIR && farmland::till(w, p)) {
        sounds::send_near(ctx_, sounds::of_block(b.TILLED_DIRT, sounds::BREAK, p), &sp);
        return;
    }
    if (target == b.CAMPFIRE) {
        cook_on_campfire(sp, p);
    } else if (target == b.MEAT_RACK) {
        use_meat_rack(sp, p);
    } else if (target == b.BED) {
        if (bed_use_) bed_use_(player, p);
    } else if (target == b.BLUEBERRY_BUSH) {
        // One that is not ripe has nothing to give. That it bears again is told by the world.
        const Text ripe = plants::bush_state({plants::bush_stage_named("Berries_Ripe"), -1}, true);
        const double near[3] = {sp.x(), sp.y(), sp.z()};
        if (w.bushes.pick(p)) ctx_.level().break_block(middle(p), b.BLUEBERRY_BUSH, ripe, nullptr, 0, near);
    } else if (target == b.OAK_DOOR) {
        toggle_door(p);
    }
}

// Opens or closes it, and everybody is told at once: its block does not change, so nothing can undo that.
void BlockHandler::toggle_door(const Pos& p) const {
    World& w = world();
    const Text before = w.own_state(p);
    sbg_door door = door::parse(before ? TextView(*before) : std::nullopt);
    door.open = door.open != 0 ? 0 : 1;
    const std::string state = door::to_state(door);
    w.set_state(p, std::string_view(state));
    if (door.open != 0) w.drop_torches(p, true);  // those on a door that swung away
    ctx_.broadcast(Packet::of(net::BlockStateS2C{p.x, p.y, p.z, state, 0}));
}

// One of what he holds goes on a fire. His client has taken it out of his hand already.
void BlockHandler::cook_on_campfire(Player& sp, const Pos& p) const {
    Containers& containers = ctx_.level().containers();
    const auto fire = std::static_pointer_cast<Fire>(containers.find(SBG_CAMPFIRE, p));
    const ItemStack& held = sp.inventory().held();
    const int32_t item = held.empty() ? blocks().AIR : held.item;
    const auto free_spot = [&] { return std::any_of(fire->spots(), fire->spots() + SBG_FIRE_SPOTS, [](const sbg_fire_spot& s) { return s.item == 0; }); };
    const bool cooks = fire && free_spot() && ctx_.level().smelter().of({item, 1, std::nullopt}) != nullptr &&
                       sp.inventory().debit_one_with_auto_switch(item).has_value() && containers.cook(p, item);
    if (!cooks) sync_inventory(sp);
}

// With food in hand as much of it as there is room for goes on the hooks; with nothing in hand he takes what hangs on the last one.
void BlockHandler::use_meat_rack(Player& sp, const Pos& p) const {
    Containers& containers = ctx_.level().containers();
    const auto rack = containers.need(SBG_MEAT_RACK, p);
    const ItemStack held = sp.inventory().held();
    if (!held.empty()) {
        if (const int32_t fits = held.count - rack->fill(held, false); fits > 0) {
            if (const auto taken = sp.inventory().debit_stack(held.item, fits, held.state)) rack->fill(*taken, true);
        }
    } else if (const int32_t hook = rack->last(); hook >= 0) {
        ItemStack food = rack->get(hook);
        rack->set(hook, {});
        food.count -= sp.inventory().add_stack(food);
        if (!food.empty()) rack->set(hook, std::move(food));
    }
    containers.persist(SBG_MEAT_RACK, p);
    sync_inventory(sp);
}

// One size for a bucket of water. The new cell goes out with the blocks, and the states after them.
void BlockHandler::grow_stalagmite(Player& sp, const Pos& p) {
    const World& w = world();
    const Cells cells(w.cells());
    const Stalagmites all(content(), cells, static_cast<int32_t>(w.min_y()), static_cast<int32_t>(w.max_y()));
    const auto x = static_cast<int32_t>(p.x), y = static_cast<int32_t>(p.y), z = static_cast<int32_t>(p.z);
    const int32_t selected = sp.inventory().selected_hotbar_slot();
    if (!is_bucket(sp.inventory().slot(selected), true) || !all.can_grow(x, y, z) || !empty_bucket(sp, selected)) {
        sync_inventory(sp);
        return;
    }
    const auto grown = all.grow(x, y, z);
    if (!grown) return;
    queue_outgoing({p.x, (*grown)[0], p.z}, blocks().LIMESTONE_STALAGMITE);
    for (const int32_t at : *grown) queue_state_echo({p.x, at, p.z});
}

}  // namespace stonebreak::server
