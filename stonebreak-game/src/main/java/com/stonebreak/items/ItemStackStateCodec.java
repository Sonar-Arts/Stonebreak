package com.stonebreak.items;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.ItemsAbi;
import com.stonebreak.abi.ItemsAbi.sbg_stack;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.GameContent;
import java.lang.foreign.MemorySegment;

/**
 * Encodes one {@link ItemStack} as the compact token stored inside per-block state
 * strings ({@code Chunk.blockStates}) and slot intents — shared by every block that
 * holds items (furnace, crafting table) so they all persist stacks identically.
 *
 * <p>Token format: {@code kind:id:count[:state]}, where kind is {@code B} (BlockType) or
 * {@code I} (ItemType) and the optional fourth field is the stack's named SBO state
 * (e.g. a filled bucket). An empty stack is {@code B:0:0}. The state field is only
 * written when it is a plain identifier, so it can never collide with the {@code :},
 * {@code |}, {@code ;} and {@code =} separators the enclosing strings use.
 */
public final class ItemStackStateCodec {

    /** The token for an empty slot. */
    public static final String EMPTY_TOKEN = "B:0:0";

    private ItemStackStateCodec() {
        throw new UnsupportedOperationException("Utility class");
    }

    /** A fresh empty stack (never shared — callers mutate stacks in place). */
    public static ItemStack empty() {
        return new ItemStack(0, 0);
    }

    public static String encode(ItemStack s) {
        if (s == null || s.isEmpty()) return EMPTY_TOKEN;
        try (Scratch scratch = Scratch.open()) {
            MemorySegment stack = s.in(scratch);
            return scratch.text((out, cap) -> ItemsAbi.sbg_stack_encode(GameContent.handle(), stack, out, cap));
        }
    }

    /** Parses a token from {@link #encode}; anything malformed or unknown decodes to empty. */
    public static ItemStack decode(String v) {
        if (v == null || v.isEmpty()) return empty();
        try (Scratch s = Scratch.open()) {
            int room = 3 * v.length() + 1; // no state is longer than all of it
            MemorySegment stack = s.bytes(sbg_stack.BYTES);
            GameLibrary.check(ItemsAbi.sbg_stack_decode(GameContent.handle(), s.of(v), stack, s.bytes(room), room));
            return NativeStacks.read(stack, 0);
        }
    }

    /** Clamps an untrusted (client-sent) stack to its max stack size; null/empty → empty. */
    public static ItemStack clamp(ItemStack s) {
        if (s == null || s.isEmpty()) return empty();
        if (s.getCount() > s.getMaxStackSize()) {
            s.setCount(s.getMaxStackSize());
        }
        return s;
    }
}
