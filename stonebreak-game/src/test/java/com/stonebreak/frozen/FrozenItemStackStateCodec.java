package com.stonebreak.frozen;

import com.stonebreak.items.Item;
import com.stonebreak.items.ItemType;


import com.stonebreak.blocks.BlockType;

import java.util.regex.Pattern;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public final class FrozenItemStackStateCodec {

    /** The token for an empty slot. */
    public static final String EMPTY_TOKEN = "B:0:0";

    /**
     * 32 chars keeps a full 9-slot crafting grid under {@code BlockStateS2C}'s 512-char bound.
     * Single interior spaces are allowed — SBO state names may be words ("Reeled in") — and
     * collide with none of the separators.
     */
    private static final Pattern SAFE_STATE =
            Pattern.compile("(?=.{1,32}$)[A-Za-z0-9_.-]+(?: [A-Za-z0-9_.-]+)*");

    private FrozenItemStackStateCodec() {
        throw new UnsupportedOperationException("Utility class");
    }

    /** A fresh empty stack (never shared — callers mutate stacks in place). */
    public static FrozenItemStack empty() {
        return new FrozenItemStack(0, 0);
    }

    public static String encode(FrozenItemStack s) {
        if (s == null || s.isEmpty()) return EMPTY_TOKEN;
        Item item = s.getItem();
        char kind = (item instanceof ItemType) ? 'I' : 'B';
        String token = kind + ":" + item.getId() + ":" + s.getCount();
        String state = s.getState();
        return (state != null && SAFE_STATE.matcher(state).matches()) ? token + ":" + state : token;
    }

    /** Parses a token from {@link #encode}; anything malformed or unknown decodes to empty. */
    public static FrozenItemStack decode(String v) {
        if (v == null || v.isEmpty()) return empty();
        String[] parts = v.split(":");
        if (parts.length != 3 && parts.length != 4) return empty();
        char kind = parts[0].isEmpty() ? 'B' : parts[0].charAt(0);
        int id    = parseInt(parts[1]);
        int count = parseInt(parts[2]);
        if (count <= 0 || id <= 0) return empty();
        String state = parts.length == 4 ? parts[3] : null;
        Item item = (kind == 'I') ? ItemType.getById(id) : BlockType.getById(id);
        return item != null ? new FrozenItemStack(item, count, state) : empty();
    }

    /** Clamps an untrusted (client-sent) stack to its max stack size; null/empty → empty. */
    public static FrozenItemStack clamp(FrozenItemStack s) {
        if (s == null || s.isEmpty()) return empty();
        if (s.getCount() > s.getMaxStackSize()) {
            s.setCount(s.getMaxStackSize());
        }
        return s;
    }

    private static int parseInt(String s) {
        // Save data may be missing or corrupted; 0 decodes to an empty slot.
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return 0; }
    }
}
