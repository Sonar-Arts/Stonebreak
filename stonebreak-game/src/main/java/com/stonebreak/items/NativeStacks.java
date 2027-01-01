package com.stonebreak.items;

import com.openmason.engine.cenda.NativeApi;
import com.stonebreak.abi.ItemsAbi.sbg_stack;
import com.stonebreak.abi.Scratch;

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

    /** A {@code sbg_stack} as a stack of its own. */
    public static ItemStack read(MemorySegment stacks, int index) {
        long at = sbg_stack.BYTES * index;
        return new ItemStack(ItemStack.byId(sbg_stack.get_item(stacks, at)), sbg_stack.get_count(stacks, at), NativeApi.text(sbg_stack.get_state(stacks, at)));
    }
}
