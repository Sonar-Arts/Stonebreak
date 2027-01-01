package com.stonebreak.items.weapon;

import com.stonebreak.abi.ContentAbi.sbg_dice;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.ItemsAbi;
import com.stonebreak.abi.ItemsAbi.sbg_weapon_stats;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.GameContent;
import com.stonebreak.gameplay.DamageDice;

import java.lang.foreign.MemorySegment;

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
    public static final WeaponStats UNARMED = fist();

    private static WeaponStats fist() {
        try (Scratch s = Scratch.open()) {
            MemorySegment stats = s.bytes(sbg_weapon_stats.BYTES);
            GameLibrary.check(ItemsAbi.sbg_item_weapon(GameContent.handle(), 0, stats));
            return of(stats);
        }
    }

    /** What a {@code sbg_weapon_stats} says. */
    static WeaponStats of(MemorySegment stats) {
        long dice = sbg_weapon_stats.dice;
        return new WeaponStats(WeaponGroup.values()[sbg_weapon_stats.get_group(stats)], DamageType.values()[sbg_weapon_stats.get_damage_type(stats)],
                new DamageDice(sbg_dice.get_count(stats, dice), sbg_dice.get_sides(stats, dice), sbg_dice.get_bonus(stats, dice)),
                sbg_weapon_stats.get_swing_seconds(stats));
    }

    public WeaponStats {
        if (group == null || damageType == null || dice == null) {
            throw new IllegalArgumentException("group, damageType and dice are required");
        }
        if (swingSeconds <= 0f) {
            throw new IllegalArgumentException("swingSeconds must be > 0");
        }
    }
}
