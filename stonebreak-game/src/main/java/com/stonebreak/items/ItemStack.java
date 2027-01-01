package com.stonebreak.items;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.ItemsAbi;
import com.stonebreak.abi.ItemsAbi.sbg_stack;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.BlockType;

import java.lang.foreign.MemorySegment;

/**
 * So many of an item, in one of its states. What stacks with what, and how much of it, is libstonebreak's to say ({@code stonebreak/items.h}).
 *
 * <p>One in a slot of an {@link Inventory} is a view of that slot, whose contents are native: it changes with the slot and changes it, until another
 * stack takes the slot. From then on, like any other stack, it has values of its own.
 */
public class ItemStack {
    private Item item;
    private int count;
    /**
     * Optional named state for SBO 1.3+ items with multiple visual variants
     * (e.g. {@code "empty"}, {@code "water"}, {@code "milk"} for a wooden
     * bucket). {@code null} means "use the default state" — and is the only
     * legal value for items that don't declare any states.
     */
    private String state;

    /** The inventory and slot whose contents these are; null: its own. */
    private Inventory home;
    private int slot;

    /**
     * Creates an ItemStack with the given item and count.
     * @param item The item (BlockType or ItemType)
     * @param count The quantity
     */
    public ItemStack(Item item, int count) {
        this(item, count, null);
    }

    /**
     * Creates an ItemStack with an explicit named state (SBO 1.3+).
     */
    public ItemStack(Item item, int count, String state) {
        if (item == null || count < 0) {
            this.item = BlockType.AIR;
            this.count = 0;
        } else {
            this.item = item;
            this.count = count;
        }
        this.state = orNone(state);
    }

    /**
     * Creates an ItemStack from the number of a block or an item; of a block when both have it.
     *
     * <p><strong>Renderer-path warning:</strong> a block number yields a BlockType-backed stack whose {@code asItemType()} is null. That is
     * fine for pickup/persistence, but ItemStack-backed {@code ItemDrop}s of blocks render via the block-drop path only
     * ({@code DropRenderer.renderItemDrop} falls back to it). Prefer a BlockDrop for block drops — see {@code DeathHandler} and
     * {@code ServerPlayerHandler.handleDropItem}, which resolve {@code BlockType.getById} before spawning a drop entity.
     */
    public ItemStack(int blockTypeId, int count) {
        this.item = byId(blockTypeId);
        this.count = this.item == BlockType.AIR ? 0 : Math.max(0, count);
    }

    private static String orNone(String state) {
        return state != null && !state.isBlank() ? state : null;
    }

    /** The block or item with a number; air for none. */
    static Item byId(int id) {
        BlockType block = BlockType.getById(id);
        if (block != null) return block;
        ItemType item = ItemType.getById(id);
        return item != null ? item : BlockType.AIR;
    }

    // ---- in a slot --------------------------------------------------------------------------------

    static ItemStack in(Inventory home, int slot) {
        ItemStack s = new ItemStack(BlockType.AIR, 0);
        s.moveTo(home, slot);
        return s;
    }

    /** From now on a view of the slot. */
    void moveTo(Inventory home, int slot) {
        this.home = home;
        this.slot = slot;
    }

    /** Keeps what the slot has now, and no longer follows it. */
    void leave() {
        if (home == null) return;
        item = home.itemIn(slot);
        count = home.countIn(slot);
        state = home.stateIn(slot);
        home.forget(slot);
        home = null;
    }

    /** Its slot was emptied and has the next stack already: this one is the empty one. */
    void leaveEmpty() {
        home = null;
        item = BlockType.AIR;
        count = 0;
        state = null;
    }

    private void write(Item item, int count, String state) {
        if (home != null) {
            home.write(slot, item, count, state);
        } else {
            this.item = item;
            this.count = count;
            this.state = state;
        }
    }

    /** A {@code sbg_stack}. */
    MemorySegment in(Scratch s) {
        return write(s, s.bytes(sbg_stack.BYTES), 0);
    }

    MemorySegment write(Scratch s, MemorySegment to, long at) {
        sbg_stack.set_item(to, at, getItem().getId());
        sbg_stack.set_count(to, at, getCount());
        sbg_stack.set_state(to, at, s.of(getState()));
        return to;
    }

    // ---- values -------------------------------------------------------------------------------------

    /**
     * Gets the item in this stack.
     * @return The item (BlockType or ItemType)
     */
    public Item getItem() {
        return home != null ? home.itemIn(slot) : item;
    }

    /**
     * Gets the block type ID (backwards compatibility).
     * @return The item's ID
     */
    public int getBlockTypeId() {
        return getItem().getId();
    }

    /**
     * Gets the count of items in this stack.
     * @return The item count
     */
    public int getCount() {
        return home != null ? home.countIn(slot) : count;
    }

    /**
     * Sets the count of items in this stack.
     * @param count The new count
     */
    public void setCount(int count) {
        write(getItem(), getItem() == BlockType.AIR ? 0 : Math.max(0, count), getState());
    }

    /**
     * Increments the count by the specified amount.
     * @param amount The amount to increment
     */
    public void incrementCount(int amount) {
        if (getItem() != BlockType.AIR) {
            write(getItem(), getCount() + amount, getState());
        }
    }

    /**
     * Decrements the count by the specified amount, down to 0.
     * @param amount The amount to decrement
     */
    public void decrementCount(int amount) {
        if (getItem() != BlockType.AIR) {
            write(getItem(), Math.max(0, getCount() - amount), getState());
        }
    }

    /**
     * Checks if this ItemStack is empty.
     * @return True if empty or air
     */
    public boolean isEmpty() {
        return getCount() <= 0 || getItem() == BlockType.AIR;
    }

    /**
     * Gets the maximum stack size for this item.
     * @return The maximum stack size
     */
    public int getMaxStackSize() {
        return getItem().getMaxStackSize();
    }

    /**
     * Checks if this ItemStack can be stacked with another ItemStack. Two
     * stacks may only merge if they share both the item type AND the state
     * — empty buckets and water buckets do not stack even though both are
     * the same item. No state counts as the item's default state (see
     * {@link #statesMatch}).
     */
    public boolean canStackWith(ItemStack other) {
        if (other == null || other.isEmpty() || this.isEmpty()) {
            return false;
        }
        return getItem().isSameType(other.getItem())
                && statesMatch(getItem(), getState(), other.getState())
                && getCount() < getMaxStackSize();
    }

    /**
     * True when two states of {@code item} are the same state for stacking.
     * {@code null} means the item's default state, so a freshly crafted bucket
     * (no state) and an emptied one ({@code BUCKET_STATE_EMPTY}) match. Every
     * stack-merge rule (inventory adds, sorting, slot clicks) goes through here.
     */
    public static boolean statesMatch(Item item, String a, String b) {
        if (java.util.Objects.equals(a, b)) {
            return true;
        }
        try (Scratch s = Scratch.open()) {
            return GameLibrary.check(ItemsAbi.sbg_stack_states_match(GameContent.handle(), item.getId(), s.of(a), s.of(b))) != 0;
        }
    }

    /**
     * This stack's state with no state resolved to the item's default state —
     * the value stacking compares.
     */
    public String getEffectiveState() {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> ItemsAbi.sbg_stack_state(GameContent.handle(), getItem().getId(), s.of(getState()), out, cap));
        }
    }

    /**
     * Creates a copy of this ItemStack.
     * @return A new ItemStack instance or null if empty
     */
    public ItemStack copy() {
        if (isEmpty()) {
            return null;
        }
        return new ItemStack(getItem(), getCount(), getState());
    }

    /**
     * Clears the item stack, making it empty.
     */
    public void clear() {
        write(BlockType.AIR, 0, null);
    }

    /**
     * Returns the SBO state name for this stack, or {@code null} if the
     * default state (or the item has no states).
     */
    public String getState() {
        return home != null ? home.stateIn(slot) : state;
    }

    /** Sets the SBO state name. Pass null/blank to clear (use default). */
    public void setState(String state) {
        write(getItem(), getCount(), orNone(state));
    }

    /**
     * Checks if this item can be placed as a block in the world.
     * @return True if it's a BlockType and placeable
     */
    public boolean isPlaceable() {
        return getItem() instanceof BlockType block && block.isPlaceable();
    }

    /**
     * Gets the item as a BlockType if it is one.
     * @return BlockType if placeable, null otherwise
     */
    public BlockType asBlockType() {
        return getItem() instanceof BlockType block ? block : null;
    }

    /**
     * Gets the item as an ItemType if it is one.
     * @return ItemType if it's an ItemType, null otherwise
     */
    public ItemType asItemType() {
        return getItem() instanceof ItemType type ? type : null;
    }

    /**
     * Checks if this item is a tool.
     * @return True if it's an ItemType tool
     */
    public boolean isTool() {
        return getItem() instanceof ItemType type && type.isTool();
    }

    /**
     * Checks if this item is a food item.
     * @return True if it's an ItemType food
     */
    public boolean isFood() {
        return getItem() instanceof ItemType type && type.isFood();
    }

    /**
     * Gets the item's category.
     * @return The item category
     */
    public ItemCategory getCategory() {
        return getItem().getCategory();
    }

    /**
     * Gets the display name of the item.
     * @return The item's name
     */
    public String getName() {
        return getItem().getName();
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (obj == null || getClass() != obj.getClass()) return false;
        ItemStack other = (ItemStack) obj;
        return getCount() == other.getCount()
                && getItem().equals(other.getItem())
                && java.util.Objects.equals(getState(), other.getState());
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(getItem(), getCount(), getState());
    }

    @Override
    public String toString() {
        String state = getState();
        return "ItemStack{" +
                "item=" + getItem().getName() +
                ", count=" + getCount() +
                (state != null ? ", state=" + state : "") +
                '}';
    }
}
