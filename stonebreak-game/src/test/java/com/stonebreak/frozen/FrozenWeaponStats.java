package com.stonebreak.frozen;

import com.stonebreak.items.weapon.WeaponGroup;
import com.stonebreak.items.weapon.DamageType;



/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public record FrozenWeaponStats(WeaponGroup group, DamageType damageType, FrozenDamageDice dice, float swingSeconds) {

    /** Bare fist, and any item without weapon stats. */
    public static final FrozenWeaponStats UNARMED = new FrozenWeaponStats(WeaponGroup.UNARMED, DamageType.BLUNT,
            new FrozenDamageDice(1, 2, 0f), 0.30f);

    public FrozenWeaponStats {
        if (group == null || damageType == null || dice == null) {
            throw new IllegalArgumentException("group, damageType and dice are required");
        }
        if (swingSeconds <= 0f) {
            throw new IllegalArgumentException("swingSeconds must be > 0");
        }
    }
}
