package com.stonebreak.items.weapon;

import com.stonebreak.gameplay.DamageDice;

/**
 * Melee stats of a held item.
 *
 * @param group        how the weapon is wielded (selects the proficiency rank)
 * @param damageType   kind of damage a hit deals
 * @param dice         damage dice rolled per hit
 * @param swingSeconds base time between hits for a trained wielder
 */
public record WeaponStats(WeaponGroup group, DamageType damageType, DamageDice dice, float swingSeconds) {

    /** Bare fist, and any item without weapon stats. */
    public static final WeaponStats UNARMED = new WeaponStats(WeaponGroup.UNARMED, DamageType.BLUNT,
            new DamageDice(1, 2, 0f), 0.30f);

    public WeaponStats {
        if (group == null || damageType == null || dice == null) {
            throw new IllegalArgumentException("group, damageType and dice are required");
        }
        if (swingSeconds <= 0f) {
            throw new IllegalArgumentException("swingSeconds must be > 0");
        }
    }
}
