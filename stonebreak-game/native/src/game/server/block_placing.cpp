// What an edit leads to once it is in the world: what was inside drops, what hung there falls, what was put down gets its state. And what it costs.
#include "game/server/blocks.hpp"

#include "game/containers/containers.hpp"
#include "game/player/placing.hpp"
#include "game/server/cubes.hpp"
#include "game/server/player.hpp"
#include "game/server/player_inventory.hpp"
#include "game/server/players.hpp"
#include "game/world_rules.hpp"

namespace stonebreak::server {

namespace {

std::array<double, 3> place_of(const Player& sp) { return {sp.x(), sp.y(), sp.z()}; }

// The blocks that hold something, as far as placing and breaking them goes.
std::optional<int32_t> holder_kind(const BlockNumbers& b, int32_t block) {
    if (block == b.FURNACE) return SBG_FURNACE;
    if (block == b.CHEST) return SBG_CHEST;
    if (block == b.MEAT_RACK) return SBG_MEAT_RACK;
    if (block == b.CAMPFIRE) return SBG_CAMPFIRE;
    return std::nullopt;
}

}  // namespace

void BlockHandler::empty_container(const Player& sp, const Pos& p, int32_t before, const Text& before_state) const {
    const std::array<double, 3> near = place_of(sp);
    if (const auto kind = holder_kind(blocks(), before)) {
        const bool toward = *kind == SBG_CHEST || *kind == SBG_MEAT_RACK;
        ctx_.level().containers().broken(*kind, p, toward ? near.data() : nullptr);
    } else if (before == blocks().WORKBENCH && before_state && before_state->starts_with(Grid::prefix(SBG_OLD_WORKBENCH))) {
        Grid grid(content(), SBG_OLD_WORKBENCH, p);
        grid.read(std::string_view(*before_state));
        for (const ItemStack& s : grid.stacks()) ctx_.level().drop_toward(middle(p), s, near.data());
    }
}

void BlockHandler::leave_drops(const Player& sp, const Pos& p, int32_t block, const Text& state) const {
    // By the server's copy of what he holds: a client cannot name a better tool.
    const ItemStack& held = sp.inventory().held();
    const ItemStack* const tool = !held.empty() && content().item(held.item) != nullptr ? &held : nullptr;
    const std::array<double, 3> near = place_of(sp);
    ctx_.level().break_block(middle(p), block, state, tool, 0, near.data());
}

bool BlockHandler::apply_accepted(Player& sp, const net::BlockChangeC2S& c, int32_t incoming, int32_t before, const Text& before_state,
                                  const Debit& debit) {
    const BlockNumbers& b = blocks();
    World& w = world();
    const Pos p{c.x, c.y, c.z};
    if (before != incoming) empty_container(sp, p, before, before_state);
    // Where there was air by then nothing drops: somebody else was first, or leaves had decayed.
    if (before != b.AIR && incoming == b.AIR) leave_drops(sp, p, before, before_state);
    if (const auto kind = holder_kind(b, incoming)) ctx_.level().containers().placed(*kind, p);
    if (incoming != b.AIR && !settle(sp, c, incoming, before, debit)) return false;
    w.drop_torches(p, false);  // the world has done so already, when the block changed
    if (!w.solid(incoming)) drop_stalagmites(p, before == b.LIMESTONE_STALAGMITE);
    if (incoming == b.SNOW) {
        w.set_snow(p, 1);
    } else if (before == b.SNOW && incoming == b.AIR) {
        w.set_snow(p, 0);
    }
    // A bucket poured into flowing water is air and then water, which goes out as one change to water. A client that has water there does nothing
    // about that, and would keep the old level.
    if (incoming == b.WATER) {
        if (const int32_t water = w.water(p); water >= 0) on_server_water_change(p, water);
    }
    // A water plant leaves its water.
    const bool leaves_water = (content().rules(before) & SBG_GROWS_IN_WATER) != 0 && incoming == b.AIR;
    queue_outgoing(p, leaves_water ? b.WATER : incoming);
    return true;
}

// Gives a new block its state: as the client proposes where only it knows (which face was clicked, how he stood), by the rules it placed it by. False:
// it cannot stay there, a torch that nothing holds or a bush on bad ground. Then the cell is as before and he has back what it took.
bool BlockHandler::settle(Player& sp, const net::BlockChangeC2S& c, int32_t incoming, int32_t before, const Debit& debit) {
    World& w = world();
    const Pos p{c.x, c.y, c.z};
    const placing::Settled placed =
        placing::settle(content(), Cells(w.cells()), {c.x, c.y, c.z}, incoming, before, std::string_view(c.state), {sp.x(), sp.z(), sp.yaw()});
    if (placed.refused) {
        w.set(p, before);
        queue_outgoing(p, before);
        send_revert(sp, p);
        refund(sp, debit);
        return false;
    }
    if (placed.state) w.set_state(p, std::string_view(*placed.state));
    if (placed.facing != SBG_NONE) w.set_facing(p, placed.facing);
    if (placed.told) queue_state_echo(p);
    return true;
}

// The rest of one that was broken, or those that stood on the block that is gone. Of the first only the broken cell has dropped something; each of the
// others drops its own.
void BlockHandler::drop_stalagmites(const Pos& p, bool was_one) {
    const World& w = world();
    const Cells cells(w.cells());
    const Stalagmites all(content(), cells, static_cast<int32_t>(w.min_y()), static_cast<int32_t>(w.max_y()));
    const Stalagmites::Fallen fallen = all.after_break(static_cast<int32_t>(p.x), static_cast<int32_t>(p.y), static_cast<int32_t>(p.z), was_one);
    for (const int32_t y : fallen.anchors) ctx_.level().break_block(middle({p.x, y, p.z}), blocks().LIMESTONE_STALAGMITE, std::nullopt, nullptr, 0, nullptr);
    for (const int32_t y : fallen.removed) queue_outgoing({p.x, y, p.z}, blocks().AIR);
}

// Air where the server has a source of water. Flowing water is never scooped: a bucket poured into it comes as air and then water, and that air must
// not fill the bucket.
bool BlockHandler::is_scoop(const Pos& p, int32_t incoming, int32_t before) const {
    if (incoming != blocks().AIR || before != blocks().WATER) return false;
    const int32_t water = world().water(p);
    return water >= 0 && World::level(water) == SBG_WATER_SOURCE;
}

// ---- what it costs ------------------------------------------------------------------------------------------------------------------------

std::optional<BlockHandler::Debit> BlockHandler::debit_for_placement(Player& sp, int32_t incoming) const {
    const BlockNumbers& b = blocks();
    const ItemNumbers& items = content().items;
    if (incoming == b.WATER) {
        // Out of the bucket in hand; without one, water as a block.
        const int32_t selected = sp.inventory().selected_hotbar_slot();
        if (!is_bucket(sp.inventory().slot(selected), true)) return take_one(sp, incoming);
        if (!empty_bucket(sp, selected)) return std::nullopt;
        return Debit{Debit::A_POUR, items.WOODEN_BUCKET, std::nullopt};
    }
    if (incoming == b.TORCH_PLACED) {
        const sbg_item* const torch = content().item_table().object("stonebreak:torch");
        return take_item_or_block(sp, torch == nullptr ? incoming : torch->number, incoming);
    }
    if (incoming == b.BLUEBERRY_BUSH) return take_item_or_block(sp, items.BLUEBERRY, incoming);
    if (incoming == b.WHEAT_CROP) return take_item_or_block(sp, items.WHEAT_SEEDS, incoming);
    return take_one(sp, incoming);
}

// For a block that an item places which has another number: he may have either. What is in his hand goes first, as on the client.
std::optional<BlockHandler::Debit> BlockHandler::take_item_or_block(Player& sp, int32_t item, int32_t block) const {
    const int32_t first = sp.inventory().held_item_id() == block ? block : item;
    const int32_t second = first == block ? item : block;
    auto taken = take_one(sp, first);
    return taken || second == first ? taken : take_one(sp, second);
}

std::optional<BlockHandler::Debit> BlockHandler::take_one(Player& sp, int32_t item) const {
    const auto taken = sp.inventory().debit_one_with_auto_switch(item);
    if (!taken) return std::nullopt;
    return Debit{Debit::AN_ITEM, item, taken->state};
}

void BlockHandler::refund(Player& sp, const Debit& debit) const {
    if (debit.what == Debit::NOTHING) return;
    if (debit.what == Debit::A_POUR) {
        // Into an empty bucket he still has. A new one with water would be one more than there was.
        if (const int32_t slot = find_bucket(sp, false); slot >= 0) fill_bucket(sp, slot);
    } else if (sp.inventory().add_to_selected_first(debit.item, debit.state) == 0) {
        ctx_.parts.players->spawn_toss_drop(sp, debit.item, 1, debit.state);
    }
    sync_inventory(sp);
}

// ---- buckets ------------------------------------------------------------------------------------------------------------------------------

bool BlockHandler::is_bucket(const ItemStack& s, bool water) const {
    return !s.empty() && s.item == content().items.WOODEN_BUCKET && (s.state == kWaterBucket) == water;
}

int32_t BlockHandler::find_bucket(const Player& sp, bool water) const {
    const PlayerInventory& has = sp.inventory();
    if (is_bucket(has.held(), water)) return has.selected_hotbar_slot();
    for (int32_t i = 0; i < PlayerInventory::TOTAL_SLOTS; i++) {
        if (is_bucket(has.slot(i), water)) return i;
    }
    return -1;
}

// One bucket of a slot, as the client does it: one alone becomes the other where it is; of more one goes, and the other is put where there is room or
// falls beside him. False when that cannot be, and then nothing has changed.
bool BlockHandler::convert_one_bucket(Player& sp, int32_t slot, std::string_view to) const {
    PlayerInventory& has = sp.inventory();
    const int32_t bucket = content().items.WOODEN_BUCKET;
    ItemStack& s = has.slot(slot);
    if (s.empty() || s.item != bucket) return false;
    if (s.count == 1) {
        has.set_slot(slot, {bucket, 1, std::string(to)});
        return true;
    }
    s.count--;
    if (has.add(bucket, 1, std::string(to)) == 1) return true;
    if (!ctx_.has_level() || sp.last_state_ns() == 0) {
        s.count++;
        return false;
    }
    ctx_.parts.players->spawn_toss_drop(sp, bucket, 1, std::string(to));
    return true;
}

}  // namespace stonebreak::server
