package com.stonebreak.items;

import java.util.Iterator;
import java.util.NoSuchElementException;

/** A row of slots with stacks in them, read and written in place: a chest's ({@link StackSlots}), or one that somebody keeps in an array. */
public interface StackRow extends Iterable<ItemStack> {

    int size();

    /** What is in a slot, to change in place; null where the row keeps nulls for empty slots. */
    ItemStack get(int slot);

    void set(int slot, ItemStack stack);

    static StackRow of(ItemStack[] stacks) {
        return new StackRow() {
            @Override
            public int size() {
                return stacks.length;
            }

            @Override
            public ItemStack get(int slot) {
                return stacks[slot];
            }

            @Override
            public void set(int slot, ItemStack stack) {
                stacks[slot] = stack;
            }
        };
    }

    @Override
    default Iterator<ItemStack> iterator() {
        return new Iterator<>() {
            private int next;

            @Override
            public boolean hasNext() {
                return next < size();
            }

            @Override
            public ItemStack next() {
                if (!hasNext()) throw new NoSuchElementException();
                return get(next++);
            }
        };
    }
}
