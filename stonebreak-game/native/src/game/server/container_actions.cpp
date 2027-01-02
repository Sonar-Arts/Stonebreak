#include "game/server/container_actions.hpp"

#include "game/block_state.hpp"
#include "game/error.hpp"
#include "game/net/world.hpp"
#include "game/server/crafting.hpp"
#include "game/server/player.hpp"
#include "game/server/players.hpp"
#include "stonebreak/generation.h"

#include <algorithm>
#include <optional>
#include <string>
#include <utility>
#include <vector>

namespace stonebreak::server {

namespace {

using Click = net::ContainerActionC2S;

constexpr int32_t HOTBAR = PlayerInventory::HOTBAR_SIZE;
constexpr int32_t ALL = PlayerInventory::TOTAL_SLOTS;

bool in_bounds(int32_t y) { return y >= SBG_MIN_Y && y < SBG_MAX_Y; }

// The kind of holder a screen belongs to, or SBG_NONE for one without a block.
int32_t holder_of(int8_t container) {
    if (container == Click::FURNACE) return SBG_FURNACE;
    return container == Click::CHEST ? int32_t{SBG_CHEST} : SBG_NONE;
}

// The ones that put something from the cursor into the slot.
bool deposits_carried(int8_t action) { return action == Click::PUT_ALL || action == Click::MERGE || action == Click::SWAP || action == Click::DROP_ONE; }

bool of_player(int8_t region) { return region == Click::HOTBAR || region == Click::PACK; }

// A click is for the block its screen belongs to: otherwise a furnace could be changed and nobody would hear of it.
bool belongs(int8_t region, int8_t container) {
    switch (region) {
        case Click::HOTBAR:
        case Click::PACK: return container == Click::FURNACE || container == Click::INVENTORY || container == Click::CHEST;
        case Click::CHEST_SLOTS: return container == Click::CHEST;
        case Click::FURNACE_INPUT:
        case Click::FURNACE_FUEL:
        case Click::FURNACE_OUTPUT: return container == Click::FURNACE;
        case Click::EQUIPMENT: return container == Click::INVENTORY;
        default: return false;
    }
}

bool without_slot(int8_t action) {
    return action == Click::TAKE_OUTPUT || action == Click::GATHER || action == Click::SORT || action == Click::DEPOSIT_CARRIED || action == Click::DROP_CARRIED;
}

}  // namespace

// ---- a slot -----------------------------------------------------------------------------------------------------------------------------

ItemStack SlotClick::Slot::get() const {
    return kind_ == OWN ? inventory_->slot(at_) : kind_ == WORN ? inventory_->equipment(at_) : block_->get(at_);
}

void SlotClick::Slot::set(ItemStack stack) {
    if (kind_ == OWN) {
        inventory_->set_slot(at_, std::move(stack));
    } else if (kind_ == WORN) {
        inventory_->set_equipment(at_, std::move(stack));
    } else {
        block_->set(at_, stack.empty() ? ItemStack{} : std::move(stack));
    }
}

void SlotClick::Slot::set_count(int32_t count) {
    if (kind_ == BLOCK) {
        ItemStack s = block_->get(at_);
        s.count = count;
        block_->set(at_, count <= 0 ? ItemStack{} : std::move(s));
        return;
    }
    ItemStack& s = kind_ == OWN ? inventory_->slot(at_) : inventory_->equipment(at_);
    s.count = count;
    if (s.empty()) s = {};
}

SlotClick::Slot SlotClick::slot(int8_t region, int32_t at) const {
    switch (region) {
        case Click::HOTBAR: return at < 0 || at >= HOTBAR ? Slot() : Slot(inventory_, Slot::OWN, at);
        case Click::PACK: return at < 0 || at >= PlayerInventory::MAIN_SIZE ? Slot() : Slot(inventory_, Slot::OWN, HOTBAR + at);
        case Click::EQUIPMENT: return at < 0 || at >= PlayerInventory::EQUIPMENT_SLOTS ? Slot() : Slot(inventory_, Slot::WORN, at);
        case Click::FURNACE_INPUT:
        case Click::FURNACE_FUEL:
        case Click::FURNACE_OUTPUT: {
            auto furnace = block_();
            return furnace == nullptr ? Slot() : Slot(std::move(furnace), region - Click::FURNACE_INPUT);  // whichever slot it says
        }
        case Click::CHEST_SLOTS: {
            auto chest = block_();
            return chest == nullptr || at < 0 || at >= static_cast<int32_t>(chest->view().size()) ? Slot() : Slot(std::move(chest), at);
        }
        default: return {};
    }
}

// ---- whether it can be ------------------------------------------------------------------------------------------------------------------

bool SlotClick::furnace_takes() const {
    const ItemStack& carried = inventory_.carried();
    if (carried.empty()) return true;
    if (block_() == nullptr || smelter_ == nullptr) return false;
    return a_.region == Click::FURNACE_FUEL ? smelter_->burn_ticks(carried.item) > 0 : smelter_->of(carried) != nullptr;
}

bool SlotClick::allowed() const {
    if (a_.action < 0 || a_.action > Click::DROP_CARRIED || a_.count < 0) return false;
    const bool has_origin = a_.origin_region != Click::NO_REGION;
    if (!belongs(a_.region, a_.container_kind) || (has_origin && !belongs(a_.origin_region, a_.container_kind))) return false;
    // A stack comes from one of his own slots or from nowhere: a swap writes there, and would get anything into a furnace.
    if (has_origin && !of_player(a_.origin_region)) return false;

    const bool deposits = deposits_carried(a_.action);
    if (a_.region == Click::FURNACE_OUTPUT && deposits) return false;
    if (a_.region == Click::EQUIPMENT && deposits
        && (a_.slot < 0 || a_.slot >= PlayerInventory::EQUIPMENT_SLOTS || inventory_.carried().empty() || !worn_accepts(content_, a_.slot, inventory_.carried().item))) {
        return false;
    }
    if (deposits && (a_.region == Click::FURNACE_FUEL || a_.region == Click::FURNACE_INPUT) && !furnace_takes()) return false;
    const Slot target = slot(a_.region, a_.slot), origin = slot(a_.origin_region, a_.origin_slot);
    return (without_slot(a_.action) || target) && (!has_origin || origin);
}

// ---- what it does -----------------------------------------------------------------------------------------------------------------------

bool SlotClick::act() {
    Slot target = slot(a_.region, a_.slot);
    switch (a_.action) {
        case Click::TAKE_ALL: return take_all(target);
        case Click::PUT_ALL: return put_all(target);
        case Click::MERGE: return merge(target);
        case Click::SWAP: {
            Slot origin = slot(a_.origin_region, a_.origin_slot);
            return swap(target, origin);
        }
        case Click::SPLIT_HALF: return split_half(target);
        case Click::TAKE_ONE: return take_one(target);
        case Click::DROP_ONE: return drop_one(target);
        case Click::QUICK_MOVE: return quick_move(target);
        case Click::TAKE_OUTPUT:
            if (a_.region != Click::FURNACE_OUTPUT) return false;
            if (!target) throw Error("no furnace within reach to take from");  // he gets no answer, as it always was
            return take_all(target);
        case Click::GATHER: return gather();
        case Click::SORT: return sort();
        default: return false;
    }
}

void SlotClick::carry(int32_t more) {
    ItemStack& carried = inventory_.carried();
    carried.count += more;
    if (carried.empty()) carried = {};
}

bool SlotClick::take_all(Slot& s) {
    const ItemStack there = s.get();
    if (!inventory_.carried().empty() || there.empty()) return false;
    inventory_.set_carried(there);
    s.set({});
    return true;
}

bool SlotClick::put_all(Slot& s) {
    if (inventory_.carried().empty() || !s.get().empty()) return false;
    s.set(inventory_.carried());
    inventory_.set_carried({});
    return true;
}

bool SlotClick::merge(Slot& s) {
    const ItemStack& carried = inventory_.carried();
    if (carried.empty()) return false;
    const ItemStack there = s.get();
    if (there.empty()) return put_all(s);
    if (!stacks_on(there, carried)) return false;
    const int32_t n = std::min(most(there) - there.count, carried.count);
    if (n <= 0) return false;
    s.set_count(there.count + n);
    carry(-n);
    return true;
}

// Only of two different things. What was in the slot goes to where the carried stack came from, if that is still empty: half of a stack may have
// stayed there. Else it is on the cursor.
bool SlotClick::swap(Slot& s, Slot& origin) {
    const ItemStack there = s.get();
    if (inventory_.carried().empty() || there.empty() || same(there, inventory_.carried())) return false;
    s.set(inventory_.carried());
    if (origin && origin.get().empty()) {
        origin.set(there);
        inventory_.set_carried({});
    } else {
        inventory_.set_carried(there);
    }
    return true;
}

bool SlotClick::split_half(Slot& s) {
    const ItemStack there = s.get();
    if (!inventory_.carried().empty() || there.empty()) return false;
    const int32_t n = (there.count + 1) / 2;
    inventory_.set_carried({there.item, n, there.state});
    s.set_count(there.count - n);
    return true;
}

bool SlotClick::take_one(Slot& s) {
    const ItemStack there = s.get();
    if (there.empty()) return false;
    if (inventory_.carried().empty()) {
        inventory_.set_carried({there.item, 1, there.state});
    } else if (stacks_on(inventory_.carried(), there)) {
        carry(1);
    } else {
        return false;
    }
    s.set_count(there.count - 1);
    return true;
}

bool SlotClick::drop_one(Slot& s) {
    const ItemStack& carried = inventory_.carried();
    if (carried.empty()) return false;
    const ItemStack there = s.get();
    if (there.empty()) {
        s.set({carried.item, 1, carried.state});
    } else if (stacks_on(there, carried)) {
        s.set_count(there.count + 1);
    } else {
        return false;
    }
    carry(-1);
    return true;
}

bool SlotClick::quick_move(Slot& s) {
    const ItemStack there = s.get();
    if (there.empty()) return false;
    const bool own = of_player(a_.region);
    if (a_.container_kind == Click::CHEST && own) {
        const auto chest = block_();
        const int32_t left = chest == nullptr ? there.count : chest->fill(there, true);
        if (left == there.count) return false;
        s.set_count(left);
        return true;
    }
    if (a_.container_kind == Click::INVENTORY && a_.region != Click::EQUIPMENT) {
        for (int32_t worn = 0; worn < PlayerInventory::EQUIPMENT_SLOTS; worn++) {
            if (!worn_accepts(content_, worn, there.item) || !inventory_.equipment(worn).empty()) continue;
            inventory_.set_equipment(worn, there);
            s.set({});
            return true;
        }
    }
    // From the hotbar to the pack and back; from everywhere else to both. What does not fit stays.
    const int32_t added = !own ? inventory_.add_stack(there) : a_.region == Click::HOTBAR ? add_between(there, HOTBAR, ALL) : add_between(there, 0, HOTBAR);
    if (added <= 0) return false;
    s.set_count(there.count - added);
    return true;
}

int32_t SlotClick::add_between(const ItemStack& stack, int32_t from, int32_t to) {
    const int32_t fits = most(stack);
    int32_t left = stack.count;
    for (int32_t i = from; i < to && left > 0; i++) {
        ItemStack& s = inventory_.slot(i);
        if (!stacks_on(s, stack)) continue;
        const int32_t n = std::min(fits - s.count, left);
        s.count += n;
        left -= n;
    }
    for (int32_t i = from; i < to && left > 0; i++) {
        if (!inventory_.slot(i).empty()) continue;
        const int32_t n = std::min(left, fits);
        inventory_.set_slot(i, {stack.item, n, stack.state});
        left -= n;
    }
    return stack.count - left;
}

// From the pack first, then the hotbar, full stacks too: as the client does it.
bool SlotClick::gather() {
    ItemStack& carried = inventory_.carried();
    if (carried.empty()) return false;
    const int32_t fits = most(carried);
    bool moved = false;
    for (int32_t k = 0; k < ALL && carried.count < fits; k++) {
        ItemStack& s = inventory_.slot((k + HOTBAR) % ALL);
        if (!same(s, carried)) continue;
        const int32_t n = std::min(fits - carried.count, s.count);
        carried.count += n;
        s.count -= n;
        if (s.empty()) s = {};
        moved = true;
    }
    return moved;
}

// Nothing goes from the hotbar to the pack or back. The slot that is selected then comes from the client, in a packet of its own.
bool SlotClick::sort() {
    sort(0, HOTBAR);
    sort(HOTBAR, ALL);
    return true;
}

void SlotClick::sort(int32_t from, int32_t to) {
    std::vector<ItemStack> region;
    for (int32_t i = from; i < to; i++) region.push_back(inventory_.slot(i));
    stacks::sort(content_, region);
    for (int32_t i = from; i < to; i++) inventory_.set_slot(i, std::move(region[static_cast<size_t>(i - from)]));
}

// ---- with the world ---------------------------------------------------------------------------------------------------------------------

bool ContainerActions::apply(Player& sp, const Click& a) {
    record_intent(sp, a);
    SlotClick click(ctx_.content(), sp.inventory(), a, [&] { return block_at(sp, a); }, ctx_.has_level() ? &ctx_.level().smelter() : nullptr);
    const bool done = click.allowed()
                      && (a.action == Click::DEPOSIT_CARRIED ? ctx_.parts.players->deposit_carried_to_inventory_or_world(sp)
                          : a.action == Click::DROP_CARRIED  ? drop_carried(sp, a)
                                                             : click.act());
    if (!done) {
        refuse(sp, a);
        return false;
    }
    // Into the world at once, a furnace too, which otherwise waits for its tick: whatever is sent of it from now on knows of this click.
    if (const int32_t kind = holder_of(a.container_kind); kind != SBG_NONE && ctx_.has_level()) ctx_.level().containers().persist(kind, {a.x, a.y, a.z});
    // A click with a number is always answered: without that the client would take all it hears of the block later for old.
    if (a.seq != 0) echo_container(sp, a);
    return true;
}

void ContainerActions::refuse(Player& sp, const Click& a) {
    sp.send(sp.inventory_sync());
    echo_container(sp, a);
}

// Refused or not: what he hears of this block from now on says that this click was seen. Only for blocks that are there, so that a client cannot fill
// the list.
void ContainerActions::record_intent(Player& sp, const Click& a) const {
    if (a.seq != 0 && is_container_cell(a)) sp.record_slot_intent({a.x, a.y, a.z}, a.seq);
}

bool ContainerActions::is_container_cell(const Click& a) const {
    const int32_t kind = holder_of(a.container_kind);
    if (kind == SBG_NONE || !ctx_.has_level() || !in_bounds(a.y)) return false;
    const BlockNumbers& blocks = ctx_.content().blocks;
    return ctx_.world().block_there({a.x, a.y, a.z}) == (kind == SBG_FURNACE ? blocks.FURNACE : blocks.CHEST);
}

std::shared_ptr<Holder> ContainerActions::block_at(const Player& sp, const Click& a) const {
    const int32_t kind = holder_of(a.container_kind);
    if (kind == SBG_NONE || !ctx_.has_level() || !in_bounds(a.y)) return nullptr;
    if (sp.has_reported_position()) {
        const double dx = (a.x + 0.5) - sp.x(), dy = (a.y + 0.5) - sp.y(), dz = (a.z + 0.5) - sp.z();
        if (dx * dx + dy * dy + dz * dz > MAX_REACH * MAX_REACH) return nullptr;
    }
    return is_container_cell(a) ? ctx_.level().containers().need(kind, {a.x, a.y, a.z}) : nullptr;
}

void ContainerActions::echo_container(Player& sp, const Click& a) const {
    if (holder_of(a.container_kind) == SBG_NONE) return;
    std::string state;
    if (const auto block = block_at(sp, a)) {
        state = block->state();
    } else if (a.seq != 0 && is_container_cell(a)) {
        // Too far away, but the answer may not be lost: what everybody near by is sent of it.
        const Text raw = ctx_.world().state({a.x, a.y, a.z});
        state = std::string(state::payload(raw ? TextView(*raw) : std::nullopt).value_or(""));
    }
    if (!state.empty()) sp.send(net::BlockStateS2C{a.x, a.y, a.z, std::move(state), a.seq});
}

// Out of the screen: into the world.
bool ContainerActions::drop_carried(Player& sp, const Click& a) const {
    ItemStack& carried = sp.inventory().carried();
    if (carried.empty()) return false;
    const int32_t count = a.count > 0 ? std::min<int32_t>(a.count, carried.count) : carried.count;
    ctx_.parts.players->spawn_toss_drop(sp, carried.item, count, carried.state);
    carried.count -= count;
    if (carried.empty()) carried = {};
    return true;
}

void ContainerActions::handle_container_view(Player& sp, const net::ContainerViewC2S& view) {
    if (!ctx_.has_level() || (view.kind != Click::CHEST && view.kind != Click::WORKBENCH)) return;
    if (view.open) {
        const double dx = sp.x() - (view.x + 0.5), dy = sp.y() - (view.y + 0.5), dz = sp.z() - (view.z + 0.5);
        if (dx * dx + dy * dy + dz * dz > CONTAINER_VIEW_REACH * CONTAINER_VIEW_REACH) return;
    }
    const Pos at{view.x, view.y, view.z};
    if (view.kind == Click::CHEST) {
        ctx_.level().containers().view_chest(at, sp.player_id(), view.open);
    } else if (view.open) {
        ctx_.parts.crafting->return_legacy_grid(sp, at);
    }
}

void ContainerActions::release_container_views(const Player& sp) {
    if (ctx_.has_level()) ctx_.level().containers().leave_chests(sp.player_id());
}

}  // namespace stonebreak::server
