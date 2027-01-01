package com.stonebreak.items;

import com.openmason.engine.cenda.NativeApi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.ItemsAbi;
import com.stonebreak.abi.ItemsAbi.sbg_stack;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.GameContent;

import java.lang.foreign.MemorySegment;

/** Rows of stacks that Java keeps itself, for a call of libstonebreak's. */
public final class NativeStacks {

    private NativeStacks() {
    }

    /** {@code sbg_stack}s; null counts as empty. */
    static MemorySegment write(Scratch s, ItemStack[] stacks) {
        MemorySegment to = s.bytes(Math.max(1, sbg_stack.BYTES * stacks.length));
        for (int i = 0; i < stacks.length; i++) {
            long at = sbg_stack.BYTES * i;
            if (stacks[i] != null) {
                stacks[i].write(s, to, at);
            } else {
                sbg_stack.set_item(to, at, 0);
                sbg_stack.set_count(to, at, 0);
                sbg_stack.set_state(to, at, MemorySegment.NULL);
            }
        }
        return to;
    }

    static ItemStack read(MemorySegment stacks, int index) {
        long at = sbg_stack.BYTES * index;
        return new ItemStack(ItemStack.byId(sbg_stack.get_item(stacks, at)), sbg_stack.get_count(stacks, at), NativeApi.text(sbg_stack.get_state(stacks, at)));
    }

    /**
     * Moves as much of {@code from} as fits into {@code grid} — topping up stacks of the same item and state first, then empty slots — the
     * shift-click into a container, on the server and as the client's prediction alike. {@code from} keeps the rest.
     *
     * @return whether anything moved
     */
    public static boolean fill(ItemStack[] grid, ItemStack from) {
        try (Scratch s = Scratch.open()) {
            MemorySegment slots = write(s, grid), moving = from.in(s);
            if (GameLibrary.check(ItemsAbi.sbg_stacks_fill(GameContent.handle(), slots, grid.length, moving)) == 0) return false;
            for (int i = 0; i < grid.length; i++) {
                int count = sbg_stack.get_count(slots, sbg_stack.BYTES * i);
                if (grid[i] == null || grid[i].isEmpty()) {
                    if (count > 0) grid[i] = read(slots, i);
                } else if (count != grid[i].getCount()) {
                    grid[i].setCount(count);
                }
            }
            from.setCount(sbg_stack.get_count(moving));
            return true;
        }
    }
}
