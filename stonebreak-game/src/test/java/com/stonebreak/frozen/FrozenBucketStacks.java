package com.stonebreak.frozen;

import com.stonebreak.items.ItemType;


/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public final class FrozenBucketStacks {

    private FrozenBucketStacks() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * Non-mutating check for whether using the held bucket can convert it to
     * {@code newState} without losing a bucket. A single bucket always fits (in-place
     * swap); a stack needs room for the one bucket of the new state it gives up.
     */
    public static boolean canConvertHeld(FrozenInventory inventory, FrozenItemStack held, String newState) {
        if (held == null || held.isEmpty() || held.getCount() <= 1) {
            return true;
        }
        return inventory.canAddItem(new FrozenItemStack(ItemType.WOODEN_BUCKET, 1, newState));
    }

    /**
     * Converts the held bucket to {@code newState}. The caller must have passed
     * {@link #canConvertHeld} first.
     */
    public static void convertHeld(FrozenInventory inventory, FrozenItemStack held, String newState) {
        int slot = inventory.getSelectedHotbarSlotIndex();
        int count = held.getCount();
        if (count == 1) {
            inventory.setHotbarSlot(slot, new FrozenItemStack(ItemType.WOODEN_BUCKET, 1, newState));
        } else {
            inventory.setHotbarSlot(slot,
                    new FrozenItemStack(ItemType.WOODEN_BUCKET, count - 1, held.getState()));
            inventory.addItem(new FrozenItemStack(ItemType.WOODEN_BUCKET, 1, newState));
        }
    }
}
