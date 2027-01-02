// What one player has, as the server holds it: 9 slots of the hotbar and 27 of the pack, the stack on the cursor of an open screen, what is worn, and which
// slot of the hotbar is in hand. What a client does to its own is checked against this one and done here; the client's is a copy, set right by InventorySyncS2C.
//
// The thread that ticks the server is the only one that uses it.
#pragma once

#include "game/inventory.hpp"

#include <array>
#include <cstdint>
#include <optional>
#include <span>
#include <string>

namespace stonebreak::server {

class PlayerInventory {
public:
    static constexpr int32_t HOTBAR_SIZE = SBG_HOTBAR;
    static constexpr int32_t MAIN_SIZE = SBG_PACK;
    static constexpr int32_t TOTAL_SLOTS = SBG_FIRST_WORN;
    static constexpr int32_t EQUIPMENT_SLOTS = SBG_WORN;

    using Slots = std::array<ItemStack, SBG_FIRST_WORN>;
    using Equipment = std::array<ItemStack, SBG_WORN>;

    explicit PlayerInventory(const Content& content) : content_(&content) {}

    // ---- slots. The stack itself, to be changed in place; whoever takes the last of it empties the slot. For a slot that is none: an empty one that is
    // nowhere. What is set is cut to what fits in one stack.
    ItemStack& slot(int32_t index);
    const ItemStack& slot(int32_t index) const;
    void set_slot(int32_t index, ItemStack stack);

    // What is worn, by its number in stonebreak/items.h, 0 .. EQUIPMENT_SLOTS - 1. Another number throws Error.
    ItemStack& equipment(int32_t worn);
    const ItemStack& equipment(int32_t worn) const;
    void set_equipment(int32_t worn, ItemStack stack);
    Equipment equipment_snapshot() const;
    void load_equipment(std::span<const ItemStack> worn);  // missing ones are empty

    // The stack on the cursor.
    ItemStack& carried() { return carried_; }
    const ItemStack& carried() const { return carried_; }
    void set_carried(ItemStack stack);

    int32_t selected_hotbar_slot() const { return selected_; }
    bool select_hotbar_slot(int32_t slot);  // the nearest there is; whether that is another one now
    int32_t held_item_id() const;           // 0: nothing in hand
    const ItemStack& held() const { return slots_[static_cast<size_t>(selected_)]; }

    // ---- counting, taking, giving: in the 36 slots
    int32_t count_of(int32_t item) const;  // in any state
    // Takes so many of an item in any state: from the hand, the hotbar, the pack. False, and nothing is taken, when there are not enough.
    bool debit(int32_t item, int32_t count);
    // Takes them as one stack of one kind: the state of what is in hand when it is that item, or else of the first there is. None: nothing is taken.
    std::optional<ItemStack> debit_stack(int32_t item, int32_t count);
    // The same from stacks in this state only; none: the item's usual one.
    std::optional<ItemStack> debit_stack(int32_t item, int32_t count, const std::optional<std::string>& state);
    // Eats one from the hand, if it is that item and food. The next stack of the same kind moves into a hand that is empty then, as on the client.
    bool consume_held_food(int32_t item);
    // Takes one for a block that is placed, with the same refill of the hand.
    std::optional<ItemStack> debit_one_with_auto_switch(int32_t item);

    // Puts so many in: onto stacks of the same kind, then into empty slots. Returns how many went in.
    int32_t add(int32_t item, int32_t count, const std::optional<std::string>& state = std::nullopt);
    int32_t add_stack(const ItemStack& stack);
    // Gives one back, to the hand first. 1, or 0 when nothing has room.
    int32_t add_to_selected_first(int32_t item, const std::optional<std::string>& state);
    // How many `add` would take.
    int32_t room_for(int32_t item, int32_t count, const std::optional<std::string>& state = std::nullopt) const;

    // All of it as InventorySyncS2C has it: the 36 slots, the cursor, the 10 worn, the selected slot and what is in hand, with | between them.
    std::string encode() const;

    // The 36 slots as they are saved: with what is on the cursor put in, as it would be after the screen is closed. What does not fit is missing there.
    Slots persisted_slots() const;
    void load_from(std::span<const ItemStack> slots);  // missing ones are empty
    void clear();                                      // all but the selection

private:
    ItemStack normalized(ItemStack stack) const;
    bool exists(int32_t item) const;
    bool same_kind(const ItemStack& s, int32_t item, const std::optional<std::string>& state) const;
    size_t debit_order(int32_t k) const;  // the hand, the rest of the hotbar, the pack
    std::optional<ItemStack> debit_kind(int32_t item, const std::optional<std::string>& state, int32_t count);
    void refill_selected(int32_t item, const std::optional<std::string>& state);

    const Content* content_;
    Slots slots_;
    Equipment equipment_;
    ItemStack carried_;
    ItemStack nowhere_;
    int32_t selected_ = 0;
};

}  // namespace stonebreak::server
