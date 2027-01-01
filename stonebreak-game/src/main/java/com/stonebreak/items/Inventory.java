package com.stonebreak.items;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.ItemsAbi;
import com.stonebreak.abi.ItemsAbi.sbg_slot;
import com.stonebreak.abi.ItemsAbi.sbg_slot_change;
import com.stonebreak.abi.ItemsAbi.sbg_stack;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.ui.inventoryScreen.InventoryScreen;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * What a player carries and wears, in fixed slots. The slots and what happens in them are libstonebreak's ({@code sbg_inventory},
 * {@code stonebreak/items.h}, #479); this class hands out the stacks in them as objects, and tells the session and the screen what is selected.
 */
public class Inventory {

    /** Equipment slot types. Order determines the rendering grid layout (index = slot id). */
    public enum EquipmentSlot {
        HEAD, CHEST, LEGS, BOOTS, NECK, RING_1, RING_2, BRACELET, TRINKET_1, TRINKET_2;

        public static final int COUNT = ItemsAbi.SBG_WORN;

        /**
         * Whether {@code item} may be worn here. Only the trinket slots work so far; the others are
         * drawn but take nothing.
         */
        public boolean accepts(Item item) {
            return item != null && GameLibrary.check(ItemsAbi.sbg_worn_accepts(GameContent.handle(), ordinal(), item.getId())) != 0;
        }

        /** The first empty slot that takes {@code item}, or null. */
        public static EquipmentSlot firstFree(Item item, java.util.function.Function<EquipmentSlot, ItemStack> worn) {
            for (EquipmentSlot slot : values()) {
                if (slot.accepts(item) && worn.apply(slot).isEmpty()) return slot;
            }
            return null;
        }

        /** The slot with this ordinal, or null. */
        public static EquipmentSlot at(int index) {
            return index >= 0 && index < COUNT ? values()[index] : null;
        }
    }

    public static final int HOTBAR_SIZE = ItemsAbi.SBG_HOTBAR;
    public static final int MAIN_INVENTORY_ROWS = 3;
    public static final int MAIN_INVENTORY_COLS = 9;
    public static final int MAIN_INVENTORY_SIZE = MAIN_INVENTORY_ROWS * MAIN_INVENTORY_COLS; // 27 slots
    public static final int TOTAL_SLOTS = HOTBAR_SIZE + MAIN_INVENTORY_SIZE; // 36 slots

    /** {@code sbg_inventory*}; it goes with this object. */
    private final MemorySegment inventory;
    /** Its {@code sbg_slot}s, which only native calls change. */
    private final MemorySegment slots;
    /** The stacks somebody got from {@link #slot}: they follow what is in their slots. */
    private final ItemStack[] views = new ItemStack[ItemsAbi.SBG_SLOTS];
    private InventoryScreen inventoryScreen; // Reference to InventoryScreen for tooltip

    /** Creates a new inventory with empty slots. Starting items are for new players only ({@link #initializeStartingItems}). */
    public Inventory() {
        MemorySegment made = ItemsAbi.sbg_inventory_create(GameContent.handle());
        if (made.equals(MemorySegment.NULL)) throw new IllegalStateException(GameLibrary.error());
        Arena mine = Arena.ofAuto();
        inventory = made.reinterpret(mine, ItemsAbi::sbg_inventory_destroy);
        slots = ItemsAbi.sbg_inventory_slots(inventory).reinterpret(sbg_slot.BYTES * ItemsAbi.SBG_SLOTS, mine, null);
    }

    // ---- slots and the stacks that stand for them -------------------------------------------------------------------------------

    /** The stack in a slot, by its native number: hotbar, pack, worn. The same object as long as that stack is there. */
    private ItemStack slot(int slot) {
        ItemStack view = views[slot];
        if (view == null) {
            view = ItemStack.in(this, slot);
            views[slot] = view;
        }
        return view;
    }

    Item itemIn(int slot) {
        return ItemStack.byId(sbg_slot.get_item(slots, sbg_slot.BYTES * slot));
    }

    int countIn(int slot) {
        return sbg_slot.get_count(slots, sbg_slot.BYTES * slot);
    }

    String stateIn(int slot) {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> ItemsAbi.sbg_inventory_state(inventory, slot, out, cap));
        }
    }

    void write(int slot, Item item, int count, String state) {
        try (Scratch s = Scratch.open()) {
            MemorySegment stack = s.bytes(sbg_stack.BYTES);
            sbg_stack.set_item(stack, item.getId());
            sbg_stack.set_count(stack, count);
            sbg_stack.set_state(stack, s.of(state));
            GameLibrary.check(ItemsAbi.sbg_inventory_set(inventory, slot, stack));
        }
    }

    /** Its view has left the slot. */
    void forget(int slot) {
        views[slot] = null;
    }

    /** The views of these slots (bit = slot) keep what they show: another stack is about to come in. */
    private void release(long replaced) {
        for (int i = 0; i < views.length; i++) {
            if ((replaced >> i & 1) != 0 && views[i] != null) views[i].leave();
        }
    }

    /** Puts a stack into a slot; from then on {@code stack} is that slot. */
    private void put(int slot, ItemStack stack) {
        if (stack != null && stack == views[slot] && !stack.isEmpty()) return;
        release(1L << slot);
        if (stack == null || stack.isEmpty()) {
            write(slot, BlockType.AIR, 0, null);
            return;
        }
        stack.leave(); // of another slot, which keeps its own
        write(slot, stack.getItem(), stack.getCount(), stack.getState());
        stack.moveTo(this, slot);
        views[slot] = stack;
    }

    @FunctionalInterface
    private interface Change {
        int run(int apply, MemorySegment change);
    }

    /** Asks which slots a call will give another stack, lets go of their views and then makes it. */
    private int change(Change call) {
        try (Scratch s = Scratch.open()) {
            MemorySegment change = s.bytes(sbg_slot_change.BYTES);
            GameLibrary.check(call.run(0, change));
            release(sbg_slot_change.get_replaced(change));
            return GameLibrary.check(call.run(1, change));
        }
    }

    /**
     * Initialize inventory with starting items.
     * Called explicitly for new players only (not when loading from save).
     */
    public void initializeStartingItems() {
        StartingItems.applyTo(this);

        // Initial tooltip will be triggered by Game.init() after setInventoryScreen is called.
    }

    /**
     * Adds multiple items of the given block type to the inventory.
     * Tries to stack with existing items or find an empty slot.
     * @param blockTypeId The ID of the block type to add.
     * @param count The number of items to add.
     * @return True if all items were successfully added, false if inventory is full or couldn't add all.
     */
    public final boolean addItem(int blockTypeId, int count) {
        // An id carries no state, so the items arrive in the default state and
        // only merge with default-state stacks (issue #350).
        return addItem(new ItemStack(blockTypeId, count));
    }

    /**
     * Adds an entire ItemStack to the inventory.
     * Tries to stack with existing items or find an empty slot.
     * @param itemStack The ItemStack to add.
     * @return True if the entire itemStack was successfully added, false otherwise.
     */
    public boolean addItem(ItemStack itemStack) {
        if (itemStack == null || itemStack.isEmpty()) {
            return true; // Adding nothing is success
        }
        return addItemAndReturnCount(itemStack) == itemStack.getCount();
    }

    /**
     * Adds an ItemStack to the inventory without mutating it, returning the number
     * of items actually added (partial fills are possible when there is no room).
     * Stacks with existing items first (state must match), then fills empty slots.
     */
    public int addItemAndReturnCount(ItemStack itemStack) {
        if (itemStack == null || itemStack.isEmpty()) {
            return 0;
        }
        try (Scratch s = Scratch.open()) {
            MemorySegment stack = itemStack.in(s);
            int count = itemStack.getCount();
            return count - change((apply, change) -> ItemsAbi.sbg_inventory_add(inventory, stack, apply, change));
        }
    }

    /**
     * Non-mutating capacity check: a dry run of {@link #addItemAndReturnCount}'s placement,
     * so the answer cannot drift from what an add would really do.
     * @return True if the entire stack would fit right now.
     */
    public boolean canAddItem(ItemStack itemStack) {
        if (itemStack == null || itemStack.isEmpty()) {
            return true;
        }
        try (Scratch s = Scratch.open()) {
            return GameLibrary.check(ItemsAbi.sbg_inventory_add(inventory, itemStack.in(s), 0, MemorySegment.NULL)) == 0;
        }
    }

    /**
     * Adds multiple items of the given block type to the inventory.
     * @param blockTypeId The ID of the block type to add.
     * @param count The number of items to add.
     * @return The number of items that were actually added to the inventory.
     */
    public int addItemsAndReturnCount(int blockTypeId, int count) {
        return addItemAndReturnCount(new ItemStack(blockTypeId, count));
    }

    /**
     * Removes a single item from the inventory.
     * @param item The item to remove
     * @return True if the item was removed
     */
    public boolean removeItem(Item item) {
        return removeItem(item, 1);
    }
    
    /**
     * Removes multiple items from the inventory.
     * @param item The item to remove
     * @param count The number of items to remove
     * @return True if all items were removed
     */
    public boolean removeItem(Item item, int count) {
        return removeItem(item.getId(), count);
    }

    /**
     * Removes multiple items of the given block type from the inventory.
     * @param blockTypeId The ID of the block type to remove.
     * @param count The number of items to remove.
     * @return True if all requested items were removed, false otherwise.
     */
    public boolean removeItem(int blockTypeId, int count) {
        try (Scratch s = Scratch.open()) {
            MemorySegment change = s.bytes(sbg_slot_change.BYTES);
            boolean all = GameLibrary.check(ItemsAbi.sbg_inventory_remove(inventory, blockTypeId, count, change)) != 0;
            int from = sbg_slot_change.get_from(change), to = sbg_slot_change.get_to(change);
            if (from >= 0) {
                // The emptied slot in hand got the next stack of the same: its view goes with it, and who has the old one has an empty stack.
                ItemStack moved = views[from], emptied = views[to];
                views[from] = null;
                views[to] = moved;
                if (moved != null) moved.moveTo(this, to);
                if (emptied != null) emptied.leaveEmpty();
            }
            return all;
        }
    }

    /**
     * Gets the total count of a specific item across all inventory slots.
     * @param item The item to count
     * @return The total count of the item
     */
    public int getItemCount(Item item) {
        return getItemCount(item.getId());
    }
    
    /**
     * Gets the total count of a specific block type across all inventory slots (backwards compatibility).
     * @param blockTypeId The ID of the block type.
     * @return The total count of the item.
     */
    public int getItemCount(int blockTypeId) {
        return ItemsAbi.sbg_inventory_count(inventory, blockTypeId);
    }

    /**
     * Checks if the inventory contains at least one of the specified item.
     * @param item The item to check for
     * @return True if the inventory contains the item
     */
    public boolean hasItem(Item item) {
        return getItemCount(item) > 0;
    }
    
    /**
     * Checks if the inventory contains at least one of the specified item (backwards compatibility).
     */
    public boolean hasItem(int blockTypeId) {
        return getItemCount(blockTypeId) > 0;
    }
    
    /**
     * Resets the inventory to starting items for a new world.
     * This clears all existing items and restores the default starting inventory.
     */
    public void resetToStartingItems() {
        for (int i = 0; i < ItemsAbi.SBG_FIRST_WORN; i++) {
            slot(i).clear();
        }
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            setEquipment(slot, null);
        }

        // Reset to starting position
        ItemsAbi.sbg_inventory_select(inventory, 0);

        // Re-initialize with starting items
        initializeStartingItems();

        System.out.println("Inventory reset to starting items for new world");
    }

    /**
     * Gets all ItemStacks in the main inventory.
     * Returns a copy to prevent direct modification.
     */
    public ItemStack[] getMainInventorySlots() {
        ItemStack[] copy = new ItemStack[MAIN_INVENTORY_SIZE];
        for(int i=0; i < MAIN_INVENTORY_SIZE; i++) {
            copy[i] = slot(HOTBAR_SIZE + i).copy(); // Use copy to prevent external modification
        }
        return copy;
    }
    
    /**
     * Gets all ItemStacks in the hotbar.
     * Returns a copy to prevent direct modification.
     */
    public ItemStack[] getHotbarSlots() {
        ItemStack[] copy = new ItemStack[HOTBAR_SIZE];
        for(int i=0; i < HOTBAR_SIZE; i++) {
            copy[i] = slot(i).copy(); // Use copy to prevent external modification
        }
        return copy;
    }

    /**
     * Gets the ItemStack in a specific hotbar slot.
     * @param index The index of the hotbar slot (0-8).
     * @return The ItemStack in that slot, or null if index is invalid.
     */
    public ItemStack getHotbarSlot(int index) {
        if (index >= 0 && index < HOTBAR_SIZE) {
            return slot(index); // Return direct reference for modification by InventoryScreen drag/drop
        }
        return null;
    }

    /**
     * Gets the ItemStack in a specific main inventory slot.
     * @param index The index of the main inventory slot (0 to MAIN_INVENTORY_SIZE-1).
     * @return The ItemStack in that slot, or null if index is invalid.
     */
    public ItemStack getMainInventorySlot(int index) {
        if (index >= 0 && index < MAIN_INVENTORY_SIZE) {
            return slot(HOTBAR_SIZE + index); // Return direct reference for modification
        }
        return null;
    }
    
    /**
     * Sets the ItemStack in a specific hotbar slot.
     * Used for drag-and-drop operations.
     * @param index The index of the hotbar slot.
     * @param stack The ItemStack to place in the slot.
     */
    public void setHotbarSlot(int index, ItemStack stack) {
        if (index >= 0 && index < HOTBAR_SIZE) {
            put(index, stack);
        }
    }

    /**
     * Sets the ItemStack in a specific main inventory slot.
     * Used for drag-and-drop operations.
     * @param index The index of the main inventory slot.
     * @param stack The ItemStack to place in the slot.
     */
    public void setMainInventorySlot(int index, ItemStack stack) {
        if (index >= 0 && index < MAIN_INVENTORY_SIZE) {
            put(HOTBAR_SIZE + index, stack);
        }
    }


    /** The worn stack in {@code slot}: a live reference, empty when nothing is worn. */
    public ItemStack getEquipment(EquipmentSlot slot) {
        return slot(ItemsAbi.SBG_FIRST_WORN + slot.ordinal());
    }

    public void setEquipment(EquipmentSlot slot, ItemStack stack) {
        put(ItemsAbi.SBG_FIRST_WORN + slot.ordinal(), stack);
    }

    /** Copies of every worn stack, by {@link EquipmentSlot} ordinal; null where nothing is worn. */
    public ItemStack[] copyEquipment() {
        ItemStack[] copy = new ItemStack[EquipmentSlot.COUNT];
        java.util.Arrays.setAll(copy, i -> slot(ItemsAbi.SBG_FIRST_WORN + i).copy());
        return copy;
    }

    /**
     * Gets the ItemStack in the currently selected hotbar slot.
     * @return The selected ItemStack, never null (but may be empty)
     */
    public ItemStack getSelectedHotbarSlot() {
        return slot(getSelectedHotbarSlotIndex());
    }
    
    /**
     * Gets the ID of the block type in the currently selected hotbar slot.
     * @return The block type ID, or BlockType.AIR.getId() if the slot is empty.
     */
    public int getSelectedBlockTypeId() {
        ItemStack selectedStack = getSelectedHotbarSlot();
        return selectedStack.isEmpty() ? BlockType.AIR.getId() : selectedStack.getBlockTypeId();
    }

    /**
     * Gets the currently selected hotbar slot index.
     * @return The index (0-8).
     */
    public int getSelectedHotbarSlotIndex() {
        return ItemsAbi.sbg_inventory_selected(inventory);
    }

    /**
     * Sets the currently selected hotbar slot index.
     * @param selectedHotbarSlotIndex The index (0-8).
     */
    public void setSelectedHotbarSlotIndex(int selectedHotbarSlotIndex) {
        if (ItemsAbi.sbg_inventory_select(inventory, selectedHotbarSlotIndex) == 0) {
            return;
        }
        // The server derives the held item from its own replica (issue #334); every
        // selection path funnels through here, and this is a no-op without a session.
        com.stonebreak.network.MultiplayerSession.sendHotbarSelect(selectedHotbarSlotIndex);
        if (inventoryScreen != null) {
            ItemStack newItem = getSelectedHotbarSlot();
            // Support all item types, not just BlockType
            if (!newItem.isEmpty()) {
                inventoryScreen.displayHotbarItemTooltip(newItem);
            }
        }
    }

    /**
     * Sets the InventoryScreen reference.
     * This is called by Game after InventoryScreen is initialized.
     * @param screen The InventoryScreen instance.
     */
    public void setInventoryScreen(InventoryScreen screen) {
        this.inventoryScreen = screen;
    }
    
    // Additional methods needed for save/load system
    
    /**
     * Gets an item from hotbar by index (alias for getHotbarSlot).
     */
    public ItemStack getHotbarItem(int index) {
        return getHotbarSlot(index);
    }
    
    /**
     * Gets an item from main inventory by index (alias for getMainInventorySlot).
     */
    public ItemStack getMainInventoryItem(int index) {
        return getMainInventorySlot(index);
    }
    
    /**
     * Gets the selected slot index (alias for getSelectedHotbarSlotIndex).
     */
    public int getSelectedSlot() {
        return getSelectedHotbarSlotIndex();
    }
    
    /**
     * Sets the selected slot index (alias for setSelectedHotbarSlotIndex).
     */
    public void setSelectedSlot(int slot) {
        setSelectedHotbarSlotIndex(slot);
    }
    
    /**
     * Sets an item in hotbar by index (alias for setHotbarSlot).
     */
    public void setHotbarItem(int index, ItemStack stack) {
        setHotbarSlot(index, stack);
    }
    
    /**
     * Sets an item in main inventory by index (alias for setMainInventorySlot).
     */
    public void setMainInventoryItem(int index, ItemStack stack) {
        setMainInventorySlot(index, stack);
    }

    /**
     * Sorts the hotbar independently of the main inventory. If the currently
     * selected slot held an item, the resulting slot holding that same item
     * type + state is reselected afterward, so the player doesn't silently
     * end up holding something else. Matching is by item type + state
     * rather than object identity, since sorting can merge stacks into new
     * ItemStack instances.
     */
    public void sortHotbar() {
        setSelectedHotbarSlotIndex(sort(0, HOTBAR_SIZE));
    }

    /** Sorts the main inventory independently of the hotbar. */
    public void sortMainInventory() {
        sort(HOTBAR_SIZE, MAIN_INVENTORY_SIZE);
    }

    /** Every slot of the region has another stack then. Returns the hotbar slot to select. */
    private int sort(int first, int count) {
        release((1L << count) - 1 << first);
        return GameLibrary.check(ItemsAbi.sbg_inventory_sort(inventory, first == 0 ? 0 : 1));
    }

    /**
     * Turns a held bucket into one in {@code newState}, one of a stack at a time ({@link BucketStacks}).
     *
     * @return whether there is, or was, room for it
     */
    boolean convertBucket(ItemStack held, String newState, boolean apply) {
        try (Scratch s = Scratch.open()) {
            MemorySegment stack = held == null ? MemorySegment.NULL : held.in(s), state = s.of(newState);
            if (!apply) return GameLibrary.check(ItemsAbi.sbg_bucket_convert(inventory, stack, state, 0, MemorySegment.NULL)) != 0;
            return change((really, change) -> ItemsAbi.sbg_bucket_convert(inventory, stack, state, really, change)) != 0;
        }
    }

    /** Sorts both regions independently; items never move between hotbar and main inventory. */
    public void sortInventory() {
        sortHotbar();
        sortMainInventory();
    }
}
