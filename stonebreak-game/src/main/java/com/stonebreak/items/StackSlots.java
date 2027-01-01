package com.stonebreak.items;

import com.stonebreak.abi.ItemsAbi.sbg_slot;
import com.stonebreak.abi.ItemsAbi.sbg_stack;
import com.stonebreak.abi.Scratch;
import com.stonebreak.blocks.BlockType;

import java.lang.foreign.MemorySegment;

/**
 * Slots whose contents are libstonebreak's: an {@link Inventory}'s, or those of a block that holds items. This hands out the stacks in them as objects.
 * One of those is a view of its slot until another stack takes the slot; then it goes on by itself with what it had.
 */
public abstract class StackSlots implements StackRow {

    /** {@code sbg_slot}s, which only native calls change. */
    private final MemorySegment slots;
    /** The stacks somebody got from {@link #get}. */
    private final ItemStack[] views;

    protected StackSlots(MemorySegment slots, int count) {
        this.slots = slots.reinterpret(sbg_slot.BYTES * count);
        this.views = new ItemStack[count];
    }

    /** The state of what is in a slot. */
    protected abstract String readState(int slot);

    /** Puts a {@code sbg_stack} into a slot. */
    protected abstract void write(int slot, MemorySegment stack);

    @Override
    public final int size() {
        return views.length;
    }

    /** Never null. The same object as long as that stack is there. */
    @Override
    public final ItemStack get(int slot) {
        ItemStack view = views[slot];
        if (view == null) {
            view = ItemStack.in(this, slot);
            views[slot] = view;
        }
        return view;
    }

    /** Puts a stack into a slot; from then on {@code stack} is that slot. Null or an empty one empties it. */
    @Override
    public final void set(int slot, ItemStack stack) {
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

    /** The views of these slots (bit = slot) keep what they show: another stack is about to come in. */
    protected final void release(long replaced) {
        for (int i = 0; i < views.length; i++) {
            if ((replaced >> i & 1) != 0 && views[i] != null) views[i].leave();
        }
    }

    /** As {@link #release} for every slot that is empty now. */
    protected final void releaseEmpty() {
        for (ItemStack view : views) {
            if (view != null && view.isEmpty()) view.leave();
        }
    }

    /** The whole stack of a slot went to another one: its view goes with it, and who has that of the other has an empty stack. */
    final void moved(int from, int to) {
        ItemStack moved = views[from], emptied = views[to];
        views[from] = null;
        views[to] = moved;
        if (moved != null) moved.moveTo(this, to);
        if (emptied != null) emptied.leaveEmpty();
    }

    final Item itemIn(int slot) {
        return ItemStack.byId(sbg_slot.get_item(slots, sbg_slot.BYTES * slot));
    }

    final int countIn(int slot) {
        return sbg_slot.get_count(slots, sbg_slot.BYTES * slot);
    }

    final String stateIn(int slot) {
        return readState(slot);
    }

    final void write(int slot, Item item, int count, String state) {
        try (Scratch s = Scratch.open()) {
            MemorySegment stack = s.bytes(sbg_stack.BYTES);
            sbg_stack.set_item(stack, item.getId());
            sbg_stack.set_count(stack, count);
            sbg_stack.set_state(stack, s.of(state));
            write(slot, stack);
        }
    }

    /** Its view has left the slot. */
    final void forget(int slot) {
        views[slot] = null;
    }
}
