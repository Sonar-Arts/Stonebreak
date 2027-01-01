package com.stonebreak.frozen;

import com.stonebreak.items.weapon.WeaponGroup;
import com.stonebreak.items.weapon.DamageType;


import com.stonebreak.items.Item;
import com.stonebreak.items.ItemType;

import java.util.Locale;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public final class FrozenWeaponTooltip {

    private FrozenWeaponTooltip() {
    }

    public static String text(Item item) {
        String name = item.getName();
        if (!(item instanceof ItemType type)) {
            return name;
        }
        FrozenWeaponStats w = FrozenWeaponRules.statsFor(type);
        if (w == FrozenWeaponStats.UNARMED) {
            return name;
        }
        return String.format(Locale.ROOT, "%s (%s, %s, %s)", name, w.group().getDisplayName(),
                w.damageType().getDisplayName(), w.dice());
    }
}
