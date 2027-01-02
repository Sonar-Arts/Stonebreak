#include "game/server/player_inventory.hpp"

#include "game/error.hpp"
#include "game/items.hpp"
#include "game/java.hpp"

#include <algorithm>
#include <utility>

namespace stonebreak::server {

namespace {

size_t worn_slot(int32_t worn) {
    if (worn < 0 || worn >= PlayerInventory::EQUIPMENT_SLOTS) throw Error("nothing is worn in slot " + std::to_string(worn));
    return static_cast<size_t>(worn);
}

// A blank state is none.
ItemStack stack_of(int32_t item, int32_t count, const std::optional<std::string>& state) {
    ItemStack out{item, count, std::nullopt};
    if (state && !java::blank(*state)) out.state = state;
    return out;
}

}  // namespace

// ---- slots ------------------------------------------------------------------------------------------------------------------------------

bool PlayerInventory::exists(int32_t item) const { return content_->item(item) != nullptr || content_->block(item) != nullptr; }

ItemStack PlayerInventory::normalized(ItemStack stack) const {
    if (stack.empty() || !exists(stack.item)) return {};
    stack.count = std::min(stack.count, stacks::most(*content_, stack.item));
    return stack;
}

ItemStack& PlayerInventory::slot(int32_t index) {
    if (index < 0 || index >= TOTAL_SLOTS) {
        nowhere_ = {};
        return nowhere_;
    }
    return slots_[static_cast<size_t>(index)];
}

const ItemStack& PlayerInventory::slot(int32_t index) const {
    static const ItemStack none;
    return index < 0 || index >= TOTAL_SLOTS ? none : slots_[static_cast<size_t>(index)];
}

void PlayerInventory::set_slot(int32_t index, ItemStack stack) {
    if (index < 0 || index >= TOTAL_SLOTS) return;
    slots_[static_cast<size_t>(index)] = normalized(std::move(stack));
}

ItemStack& PlayerInventory::equipment(int32_t worn) { return equipment_[worn_slot(worn)]; }
const ItemStack& PlayerInventory::equipment(int32_t worn) const { return equipment_[worn_slot(worn)]; }
void PlayerInventory::set_equipment(int32_t worn, ItemStack stack) { equipment_[worn_slot(worn)] = normalized(std::move(stack)); }

PlayerInventory::Equipment PlayerInventory::equipment_snapshot() const {
    Equipment out;
    for (size_t i = 0; i < out.size(); i++) {
        if (!equipment_[i].empty()) out[i] = equipment_[i];
    }
    return out;
}

void PlayerInventory::load_equipment(std::span<const ItemStack> worn) {
    for (size_t i = 0; i < equipment_.size(); i++) equipment_[i] = i < worn.size() ? normalized(worn[i]) : ItemStack{};
}

void PlayerInventory::set_carried(ItemStack stack) { carried_ = normalized(std::move(stack)); }

bool PlayerInventory::select_hotbar_slot(int32_t slot) {
    const int32_t before = std::exchange(selected_, std::clamp(slot, 0, HOTBAR_SIZE - 1));
    return selected_ != before;
}

int32_t PlayerInventory::held_item_id() const { return held().empty() ? content_->blocks.AIR : held().item; }

// ---- counting and taking ----------------------------------------------------------------------------------------------------------------

int32_t PlayerInventory::count_of(int32_t item) const {
    int32_t total = 0;
    for (const ItemStack& s : slots_) {
        if (!s.empty() && s.item == item) total += s.count;
    }
    return total;
}

size_t PlayerInventory::debit_order(int32_t k) const {
    if (k == 0) return static_cast<size_t>(selected_);
    return static_cast<size_t>(k <= selected_ ? k - 1 : k);
}

bool PlayerInventory::same_kind(const ItemStack& s, int32_t item, const std::optional<std::string>& state) const {
    return !s.empty() && s.item == item && stacks::states_match(*content_, item, s.state, state);
}

bool PlayerInventory::debit(int32_t item, int32_t count) {
    if (item == content_->blocks.AIR || count <= 0) return count == 0;
    if (count_of(item) < count) return false;
    int32_t left = count;
    for (int32_t k = 0; k < TOTAL_SLOTS && left > 0; k++) {
        ItemStack& s = slots_[debit_order(k)];
        if (s.empty() || s.item != item) continue;
        const int32_t n = std::min(left, s.count);
        left -= n;
        s.count -= n;
        if (s.empty()) s = {};
    }
    return true;
}

std::optional<ItemStack> PlayerInventory::debit_stack(int32_t item, int32_t count) {
    if (item == content_->blocks.AIR || count <= 0) return std::nullopt;
    for (int32_t k = 0; k < TOTAL_SLOTS; k++) {
        const ItemStack& s = slots_[debit_order(k)];
        if (s.empty() || s.item != item) continue;
        const std::optional<std::string> state = s.state;  // the stack may go
        return debit_kind(item, state, count);
    }
    return std::nullopt;
}

std::optional<ItemStack> PlayerInventory::debit_stack(int32_t item, int32_t count, const std::optional<std::string>& state) {
    if (item == content_->blocks.AIR || count <= 0 || !exists(item)) return std::nullopt;
    return debit_kind(item, state, count);
}

std::optional<ItemStack> PlayerInventory::debit_kind(int32_t item, const std::optional<std::string>& state, int32_t count) {
    int32_t there = 0;
    for (const ItemStack& s : slots_) {
        if (same_kind(s, item, state)) there += s.count;
    }
    if (there < count) return std::nullopt;
    int32_t left = count;
    for (int32_t k = 0; k < TOTAL_SLOTS && left > 0; k++) {
        ItemStack& s = slots_[debit_order(k)];
        if (!same_kind(s, item, state)) continue;
        const int32_t n = std::min(left, s.count);
        left -= n;
        s.count -= n;
        if (s.empty()) s = {};
    }
    return stack_of(item, count, state);
}

bool PlayerInventory::consume_held_food(int32_t item) {
    ItemStack& in_hand = slots_[static_cast<size_t>(selected_)];
    if (in_hand.empty() || in_hand.item != item || stacks::category(*content_, item) != SBG_CATEGORY_FOOD) return false;
    const auto food = items::food(*content_, item);
    if (!food || !(food->heal > 0)) return false;
    if (--in_hand.count > 0) return true;
    const std::optional<std::string> state = std::move(in_hand.state);
    in_hand = {};
    refill_selected(item, state);
    return true;
}

std::optional<ItemStack> PlayerInventory::debit_one_with_auto_switch(int32_t item) {
    const ItemStack before = held();
    std::optional<ItemStack> taken = debit_stack(item, 1);
    if (taken && !before.empty() && before.item == item && held().empty()) refill_selected(item, before.state);
    return taken;
}

void PlayerInventory::refill_selected(int32_t item, const std::optional<std::string>& state) {
    for (int32_t i = 0; i < TOTAL_SLOTS; i++) {
        ItemStack& s = slots_[static_cast<size_t>(i)];
        if (i == selected_ || !same_kind(s, item, state)) continue;
        slots_[static_cast<size_t>(selected_)] = std::exchange(s, {});
        return;
    }
}

// ---- giving -----------------------------------------------------------------------------------------------------------------------------

int32_t PlayerInventory::add(int32_t item, int32_t count, const std::optional<std::string>& state) {
    if (item == content_->blocks.AIR || count <= 0 || !exists(item)) return 0;
    const int32_t most = stacks::most(*content_, item);
    int32_t left = count;
    for (ItemStack& s : slots_) {
        if (left == 0) break;
        if (!same_kind(s, item, state) || s.count >= most) continue;
        const int32_t n = std::min(left, most - s.count);
        s.count += n;
        left -= n;
    }
    for (ItemStack& s : slots_) {
        if (left <= 0) break;
        if (!s.empty()) continue;
        const int32_t n = std::min(left, most);
        s = stack_of(item, n, state);
        left -= n;
    }
    return count - left;
}

int32_t PlayerInventory::add_stack(const ItemStack& stack) { return stack.empty() ? 0 : add(stack.item, stack.count, stack.state); }

int32_t PlayerInventory::add_to_selected_first(int32_t item, const std::optional<std::string>& state) {
    ItemStack& in_hand = slots_[static_cast<size_t>(selected_)];
    if (same_kind(in_hand, item, state) && in_hand.count < stacks::most(*content_, item)) {
        in_hand.count++;
        return 1;
    }
    return add(item, 1, state);
}

int32_t PlayerInventory::room_for(int32_t item, int32_t count, const std::optional<std::string>& state) const {
    if (item == content_->blocks.AIR || count <= 0 || !exists(item)) return 0;
    const int32_t most = stacks::most(*content_, item);
    int32_t room = 0;
    for (const ItemStack& s : slots_) {
        if (s.empty()) {
            room += most;
        } else if (same_kind(s, item, state) && s.count < most) {
            room += most - s.count;
        }
        if (room >= count) return count;
    }
    return room;
}

// ---- as a whole -------------------------------------------------------------------------------------------------------------------------

std::string PlayerInventory::encode() const {
    std::string out;
    const auto put = [&](const std::string& part) {
        if (!out.empty()) out += '|';
        out += part;
    };
    for (const ItemStack& s : slots_) put(stacks::encode(*content_, s));
    put(stacks::encode(*content_, carried_));
    for (const ItemStack& s : equipment_) put(stacks::encode(*content_, s));
    put(std::to_string(selected_));
    put(std::to_string(held_item_id()));
    return out;
}

PlayerInventory::Slots PlayerInventory::persisted_slots() const {
    PlayerInventory folded(*content_);
    folded.slots_ = slots_;
    folded.add_stack(carried_);
    return folded.slots_;
}

void PlayerInventory::load_from(std::span<const ItemStack> slots) {
    for (size_t i = 0; i < slots_.size(); i++) slots_[i] = i < slots.size() ? normalized(slots[i]) : ItemStack{};
}

void PlayerInventory::clear() {
    slots_.fill({});
    equipment_.fill({});
    carried_ = {};
}

}  // namespace stonebreak::server
