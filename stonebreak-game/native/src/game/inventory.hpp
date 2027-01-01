// Item stacks and what holds them.
#pragma once

#include "game/content.hpp"
#include "stonebreak/items.h"

#include <array>
#include <atomic>
#include <mutex>
#include <optional>
#include <span>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak {

struct ItemStack {
    int32_t item = 0;
    int32_t count = 0;
    std::optional<std::string> state;

    bool empty() const { return count <= 0 || item == 0; }
};

namespace stacks {

ItemStack of(const sbg_stack& s);  // a blank state is none
int32_t most(const Content& content, int32_t item);
int32_t category(const Content& content, int32_t item);
std::string_view title(const Content& content, int32_t item);
// The state that counts.
std::string_view state(const Content& content, const ItemStack& s);
bool states_match(const Content& content, int32_t item, const std::optional<std::string>& a, const std::optional<std::string>& b);
bool same(const Content& content, const ItemStack& a, const ItemStack& b);  // they stack

std::string encode(const Content& content, const ItemStack& s);
ItemStack decode(const Content& content, std::string_view text);

bool fill(const Content& content, std::span<ItemStack> slots, ItemStack& from);
// Throws Error, and changes nothing, when over-full stacks need more slots than there are.
void sort(const Content& content, std::span<ItemStack> slots);

}  // namespace stacks

// Any thread may call it. The numbers and counts can also be read directly (view); the rest only through the lock.
class Inventory {
public:
    explicit Inventory(const Content& content) : content_(content) {}

    const sbg_slot* view() const { return view_.data(); }
    ItemStack get(int32_t slot) const;
    void set(int32_t slot, ItemStack stack);

    int32_t add(const ItemStack& stack, bool apply, sbg_slot_change& change);
    bool remove(int32_t item, int32_t count, sbg_slot_change& change);
    int32_t count(int32_t item) const;
    int32_t selected() const { return selected_; }
    bool select(int32_t slot);
    int32_t sort(bool pack);
    bool convert_bucket(const ItemStack& held, const std::string& state, bool apply, sbg_slot_change& change);

private:
    // The caller holds the lock.
    void put(int32_t slot, ItemStack stack);
    void set_count(int32_t slot, int32_t count);
    int32_t add_locked(const ItemStack& stack, bool apply, sbg_slot_change& change);
    static size_t checked(int32_t slot);

    const Content& content_;
    mutable std::mutex mutex_;
    std::array<ItemStack, SBG_SLOTS> slots_;
    std::array<sbg_slot, SBG_SLOTS> view_{};  // the same numbers
    std::atomic<int32_t> selected_{0};
};

bool worn_accepts(const Content& content, int32_t worn, int32_t item);

}  // namespace stonebreak
