#include "game/inventory.hpp"

#include "game/block_state.hpp"
#include "game/error.hpp"
#include "game/java.hpp"

#include <algorithm>
#include <numeric>

namespace stonebreak {

namespace stacks {

ItemStack of(const sbg_stack& s) {
    ItemStack out{s.item, s.count, std::nullopt};
    if (s.state != nullptr && !java::blank(s.state)) out.state = s.state;
    return out;
}

int32_t most(const Content& content, int32_t item) {
    if (content.block(item) != nullptr) return 64;
    const sbg_item* i = content.item(item);
    return i == nullptr ? 64 : i->max_stack;
}

int32_t category(const Content& content, int32_t item) {
    const sbg_item* i = content.block(item) != nullptr ? nullptr : content.item(item);
    return i == nullptr ? SBG_CATEGORY_BLOCKS : i->category;
}

std::string_view title(const Content& content, int32_t item) {
    if (const sbg_block* b = content.block(item)) return b->title;
    const sbg_item* i = content.item(item);
    return i == nullptr ? std::string_view() : i->title;
}

namespace {

// Only items have a usual state.
const char* usual_state(const Content& content, int32_t item) { return content.block(item) != nullptr ? nullptr : content.default_state(item); }

std::optional<std::string_view> counting(const Content& content, int32_t item, const std::optional<std::string>& state) {
    if (state) return std::string_view(*state);
    const char* usual = usual_state(content, item);
    return usual == nullptr ? std::nullopt : std::optional<std::string_view>(usual);
}

}  // namespace

std::string_view state(const Content& content, const ItemStack& s) { return counting(content, s.item, s.state).value_or(""); }

bool states_match(const Content& content, int32_t item, const std::optional<std::string>& a, const std::optional<std::string>& b) {
    return a == b || counting(content, item, a) == counting(content, item, b);
}

bool same(const Content& content, const ItemStack& a, const ItemStack& b) { return a.item == b.item && states_match(content, a.item, a.state, b.state); }

std::string encode(const Content& content, const ItemStack& s) {
    if (s.empty()) return "B:0:0";
    std::string out = std::string(content.block(s.item) != nullptr ? "B:" : "I:") + std::to_string(s.item) + ":" + std::to_string(s.count);
    // The state texts these lie in use : | ; and =; a plain word has none of them.
    if (s.state && state::storable(*s.state)) out += ":" + *s.state;
    return out;
}

ItemStack decode(const Content& content, std::string_view text) {
    const std::vector<std::string_view> parts = java::split(text, ':');
    if (parts.size() != 3 && parts.size() != 4) return {};
    const int32_t item = java::parse_int(java::trim(parts[1])).value_or(0);
    const int32_t count = java::parse_int(java::trim(parts[2])).value_or(0);
    if (count <= 0 || item <= 0) return {};
    const bool is_item = parts[0].starts_with('I');
    if (is_item ? content.item(item) == nullptr : content.block(item) == nullptr) return {};
    ItemStack out{item, count, std::nullopt};
    if (parts.size() == 4 && !java::blank(parts[3])) out.state = std::string(parts[3]);
    return out;
}

bool fill(const Content& content, std::span<ItemStack> slots, ItemStack& from) {
    const int32_t before = from.count;
    const int32_t fits = most(content, from.item);
    for (ItemStack& s : slots) {
        if (from.empty()) break;
        if (s.empty() || !same(content, s, from) || s.count >= fits) continue;
        const int32_t move = std::min(fits - s.count, from.count);
        s.count += move;
        from.count -= move;
    }
    for (ItemStack& s : slots) {
        if (from.empty()) break;
        if (!s.empty()) continue;
        const int32_t move = std::min(fits, from.count);
        s = {from.item, move, from.state};
        from.count -= move;
    }
    return from.count < before;
}

void sort(const Content& content, std::span<ItemStack> slots) {
    std::vector<ItemStack> kinds;
    for (const ItemStack& s : slots) {
        if (s.empty()) continue;
        const auto known = std::find_if(kinds.begin(), kinds.end(), [&](const ItemStack& k) { return same(content, k, s); });
        if (known == kinds.end()) {
            kinds.push_back(s);
        } else {
            known->count = java::add(known->count, s.count);
        }
    }
    std::vector<ItemStack> sorted;
    for (const ItemStack& k : kinds) {
        const int32_t fits = std::max(1, most(content, k.item));
        for (int32_t left = k.count; left > 0; left -= fits) {
            sorted.push_back({k.item, std::min(left, fits), k.state});
            if (sorted.size() > slots.size()) throw Error("the stacks of this region need more than its " + std::to_string(slots.size()) + " slots");
        }
    }
    std::stable_sort(sorted.begin(), sorted.end(), [&](const ItemStack& a, const ItemStack& b) {
        if (const int32_t d = category(content, a.item) - category(content, b.item); d != 0) return d < 0;
        if (const int d = java::compare_ignore_case(title(content, a.item), title(content, b.item)); d != 0) return d < 0;
        return state(content, a) < state(content, b);
    });
    std::fill(std::move(sorted.begin(), sorted.end(), slots.begin()), slots.end(), ItemStack{});
}

}  // namespace stacks

// ---- inventories ----------------------------------------------------------------------------------------------------------------------

namespace {

constexpr int32_t kCarried = SBG_HOTBAR + SBG_PACK;

}  // namespace

size_t Inventory::checked(int32_t slot) {
    if (slot < 0 || slot >= SBG_SLOTS) throw Error("no such slot: " + std::to_string(slot));
    return static_cast<size_t>(slot);
}

void Inventory::put(int32_t slot, ItemStack stack) {
    const size_t s = checked(slot);
    slots_[s] = std::move(stack);
    view_[s] = {slots_[s].item, slots_[s].count};
}

void Inventory::set_count(int32_t slot, int32_t count) {
    const size_t s = checked(slot);
    slots_[s].count = count;
    view_[s].count = count;
}

ItemStack Inventory::get(int32_t slot) const {
    const std::lock_guard lock(mutex_);
    return slots_[checked(slot)];
}

void Inventory::set(int32_t slot, ItemStack stack) {
    const std::lock_guard lock(mutex_);
    put(slot, std::move(stack));
}

int32_t Inventory::add_locked(const ItemStack& stack, bool apply, sbg_slot_change& change) {
    if (stack.empty()) return 0;
    const int32_t fits = stacks::most(content_, stack.item);
    int32_t left = stack.count;
    for (int32_t i = 0; i < kCarried && left > 0; i++) {
        const ItemStack& s = slots_[static_cast<size_t>(i)];
        if (s.empty() || !stacks::same(content_, s, stack) || s.count >= fits) continue;
        const int32_t more = std::min(left, fits - s.count);
        left -= more;
        if (apply) set_count(i, s.count + more);
    }
    for (int32_t i = 0; i < kCarried && left > 0; i++) {
        if (!slots_[static_cast<size_t>(i)].empty()) continue;
        const int32_t more = std::min(left, fits);
        left -= more;
        change.replaced |= uint64_t{1} << i;
        if (apply) put(i, {stack.item, more, stack.state});
    }
    return left;
}

int32_t Inventory::add(const ItemStack& stack, bool apply, sbg_slot_change& change) {
    const std::lock_guard lock(mutex_);
    return add_locked(stack, apply, change);
}

bool Inventory::remove(int32_t item, int32_t count, sbg_slot_change& change) {
    if (item == 0 || count <= 0) return true;
    const std::lock_guard lock(mutex_);
    const int32_t in_hand = selected_;
    const ItemStack held = slots_[static_cast<size_t>(in_hand)];
    int32_t left = count;
    const auto take = [&](int32_t i) {
        const ItemStack& s = slots_[static_cast<size_t>(i)];
        if (left <= 0 || s.item != item || s.empty()) return;
        const int32_t n = std::min(left, s.count);
        left -= n;
        if (s.count == n) {
            put(i, {});
        } else {
            set_count(i, s.count - n);
        }
    };
    take(in_hand);
    for (int32_t i = 0; i < kCarried; i++) {
        if (i != in_hand) take(i);
    }
    // The hand was emptied: the next stack of the same goes there.
    if (held.item == item && !held.empty() && slots_[static_cast<size_t>(in_hand)].empty()) {
        for (int32_t i = 0; i < kCarried; i++) {
            ItemStack& next = slots_[static_cast<size_t>(i)];
            if (i == in_hand || next.empty() || !stacks::same(content_, held, next)) continue;
            put(in_hand, std::move(next));
            put(i, {});
            change.replaced |= uint64_t{1} << in_hand | uint64_t{1} << i;
            change.from = i;
            change.to = in_hand;
            break;
        }
    }
    return left == 0;
}

int32_t Inventory::count(int32_t item) const {
    if (item == 0) return 0;
    const std::lock_guard lock(mutex_);
    int32_t total = 0;
    for (int32_t i = 0; i < kCarried; i++) {
        const ItemStack& s = slots_[static_cast<size_t>(i)];
        if (s.item == item) total = java::add(total, s.count);
    }
    return total;
}

bool Inventory::select(int32_t slot) {
    if (slot < 0 || slot >= SBG_HOTBAR) return false;
    return selected_.exchange(slot) != slot;
}

int32_t Inventory::sort(bool pack) {
    const std::lock_guard lock(mutex_);
    const int32_t first = pack ? SBG_HOTBAR : 0;
    const std::span region(slots_.data() + first, static_cast<size_t>(pack ? SBG_PACK : SBG_HOTBAR));
    const ItemStack held = slots_[static_cast<size_t>(selected_.load())];
    stacks::sort(content_, region);
    for (size_t i = 0; i < region.size(); i++) view_[static_cast<size_t>(first) + i] = {region[i].item, region[i].count};
    if (pack || held.empty()) return selected_;
    // Stacks were joined, so what was in hand is found by what it is.
    for (int32_t i = 0; i < SBG_HOTBAR; i++) {
        const ItemStack& s = slots_[static_cast<size_t>(i)];
        if (!s.empty() && stacks::same(content_, held, s)) return i;
    }
    return selected_;
}

bool Inventory::convert_bucket(const ItemStack& held, const std::string& state, bool apply, sbg_slot_change& change) {
    const std::lock_guard lock(mutex_);
    const int32_t in_hand = selected_;
    const ItemStack one{content_.items.WOODEN_BUCKET, 1, state};
    if (!apply) {
        if (held.empty() || held.count <= 1) {
            change.replaced |= uint64_t{1} << in_hand;
            return true;
        }
        const bool room = add_locked(one, false, change) == 0;
        change.replaced |= uint64_t{1} << in_hand;
        return room;
    }
    change.replaced |= uint64_t{1} << in_hand;
    if (held.count == 1) {
        put(in_hand, one);
        return true;
    }
    put(in_hand, {content_.items.WOODEN_BUCKET, held.count - 1, held.state});
    return add_locked(one, true, change) == 0;
}

bool worn_accepts(const Content& content, int32_t worn, int32_t item) {
    // Only the two for trinkets work so far; the others are drawn and take nothing.
    return (worn == 8 || worn == 9) && item == content.items.TINKERING_TOOLS;
}

}  // namespace stonebreak
