package com.stonebreak.items;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.ItemsAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.GameContent;

import java.lang.foreign.MemorySegment;

/**
 * Sorts a region of slots that is no {@link Inventory}'s (a chest's, a server replica's): merges partial stacks of the same item type + state
 * into as few full stacks as possible, orders the result by category then name, and pads the remainder with empty (AIR) stacks. The order is
 * libstonebreak's ({@code sbg_stacks_sort}).
 */
public final class InventorySorter {

    private InventorySorter() {}

    /** Sorts a region array in place; every slot has a stack of its own afterwards. */
    public static void sortRegion(ItemStack[] region) {
        try (Scratch s = Scratch.open()) {
            MemorySegment slots = NativeStacks.write(s, region);
            GameLibrary.check(ItemsAbi.sbg_stacks_sort(GameContent.handle(), slots, region.length));
            for (int i = 0; i < region.length; i++) region[i] = NativeStacks.read(slots, i);
        }
    }
}
