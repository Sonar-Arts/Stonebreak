package com.stonebreak.items;

import com.stonebreak.abi.ItemsAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.GameContent;

/**
 * Resolves a user-typed item name to an {@link Item} — shared by the client command's
 * autocomplete-adjacent parsing and the server-side /obtain executor, so both accept the
 * same spellings (enum name, display name, {@code stonebreak:}-prefixed, underscores).
 */
public final class ItemLookup {

    private ItemLookup() {
        throw new UnsupportedOperationException("Utility class");
    }

    /** Strips a leading {@code stonebreak:} prefix, if present. */
    public static String parseName(String input) {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> ItemsAbi.sbg_item_typed_name(s.of(input), out, cap));
        }
    }

    /**
     * Finds an item by name: enum names ({@code GRASS}, {@code WOODEN_PICKAXE}), display
     * names ({@code Grass}, {@code Wooden Pickaxe}) and underscore spellings
     * ({@code wooden_pickaxe}). Null when nothing matches.
     */
    public static Item find(String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        try (Scratch s = Scratch.open()) {
            int id = ItemsAbi.sbg_item_find(GameContent.handle(), s.of(name));
            return id < 0 ? null : ItemStack.byId(id);
        }
    }
}
