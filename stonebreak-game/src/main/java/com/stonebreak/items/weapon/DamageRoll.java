package com.stonebreak.items.weapon;

import com.stonebreak.abi.ItemsAbi;

/**
 * What one attack rolled: travels with the hit so its result can show a critical for what it is.
 *
 * @param amount damage before the target's resistances and debuffs
 * @param crit   whether the dice were doubled
 * @param saved  whether the target's saving throw halved it
 */
public record DamageRoll(float amount, boolean crit, boolean saved) {

    /** A roll the target got no saving throw against, or failed it. */
    public DamageRoll(float amount, boolean crit) {
        this(amount, crit, false);
    }

    /** Damage that was never an attack roll's crit: a tick, a hazard. */
    public static DamageRoll plain(float amount) {
        return new DamageRoll(amount, false);
    }

    /** The same roll after an attacker's multiplier (Rage, Momentum). */
    public DamageRoll times(float multiplier) {
        return new DamageRoll(amount * multiplier, crit, saved);
    }

    /** What is left of it after a passed saving throw: half, rounded down, and at least 1. */
    public DamageRoll halved() {
        return new DamageRoll(ItemsAbi.sbg_hit_halved(amount), crit, true);
    }
}
