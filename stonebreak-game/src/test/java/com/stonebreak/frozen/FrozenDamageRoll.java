package com.stonebreak.frozen;

import com.stonebreak.items.weapon.WeaponGroup;
import com.stonebreak.items.weapon.DamageType;


/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public record FrozenDamageRoll(float amount, boolean crit, boolean saved) {

    /** A roll the target got no saving throw against, or failed it. */
    public FrozenDamageRoll(float amount, boolean crit) {
        this(amount, crit, false);
    }

    /** Damage that was never an attack roll's crit: a tick, a hazard. */
    public static FrozenDamageRoll plain(float amount) {
        return new FrozenDamageRoll(amount, false);
    }

    /** The same roll after an attacker's multiplier (Rage, Momentum). */
    public FrozenDamageRoll times(float multiplier) {
        return new FrozenDamageRoll(amount * multiplier, crit, saved);
    }

    /** What is left of it after a passed saving throw: half, rounded down, and at least 1. */
    public FrozenDamageRoll halved() {
        return new FrozenDamageRoll(Math.max(1f, (float) Math.floor(amount / 2f)), crit, true);
    }
}
