package com.stonebreak.player.appearance;

import com.stonebreak.mobs.sbe.BodyMounts;
import com.stonebreak.mobs.sbe.Clothing;

/**
 * Puts a look on a body (#459): every SOCKET slot of the catalog becomes one mount named after the slot, holding its
 * item's model on the item's socket; every GARMENT slot one garment named after the slot, posed with the body's
 * skeleton and hiding the skin it covers ({@link CoveredSkin}). An empty / unknown item takes it off. Slots the look
 * does not set wear the catalog's defaults (an old save gets the outfit). Tints and groups have nothing to apply to
 * yet.
 */
public final class AppearanceMounts {

    private AppearanceMounts() {
    }

    /** Dresses {@code mounts} in {@code look}; other mounts (the held object, a weapon) are left alone. */
    public static void apply(PlayerAppearance look, BodyMounts mounts) {
        CosmeticCatalog catalog = CosmeticCatalog.get();
        PlayerAppearance worn = look.withDefaults(catalog);
        for (CosmeticCatalog.Slot slot : catalog.slots()) {
            CosmeticCatalog.Item item = catalog.item(worn.item(slot.name()));
            boolean fits = item != null && item.slot().equals(slot.name());
            if (slot.garment()) {
                if (!fits) {
                    mounts.removeGarment(slot.name());
                    continue;
                }
                Clothing.wearGarment(mounts, slot.name(), item.asset(), item.variant(),
                        CoveredSkin.groupsFor(item.covers()));
            } else {
                if (!fits) {
                    mounts.remove(slot.name());
                    continue;
                }
                Clothing.wear(mounts, slot.name(), catalog.socketOf(item), item.asset(), item.variant());
            }
        }
    }
}
