package com.stonebreak.frozen;

import com.stonebreak.items.weapon.WeaponGroup;
import com.stonebreak.items.weapon.DamageType;



import java.util.random.RandomGenerator;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public final class FrozenCombatRolls {

    /** Chance for any attack, a player's or a mob's, to be a critical hit. */
    public static final float CRIT_CHANCE = 0.10f;

    private static volatile RandomGenerator loaded;

    private FrozenCombatRolls() {
    }

    public static FrozenDamageRoll attack(RandomGenerator random, FrozenDamageDice dice) {
        return attack(random, dice, 0f);
    }

    /** An attack whose crit chance is {@code bonusCritChance} better than usual (1 = a sure crit). */
    public static FrozenDamageRoll attack(RandomGenerator random, FrozenDamageDice dice, float bonusCritChance) {
        RandomGenerator r = dice(random);
        boolean crit = r.nextFloat() < CRIT_CHANCE + bonusCritChance;
        return new FrozenDamageRoll(dice.roll(crit, r), crit);
    }

    /** A spell's hit: the dice {@link FrozenDamageDice#near nearest} to {@code average}, plus a flat {@code bonus}. */
    public static FrozenDamageRoll spell(RandomGenerator random, float average, int bonus) {
        return attack(random, FrozenDamageDice.near(average).plus(bonus));
    }

    /** One of many repeating hits: rolled as a {@link #spell} is, never a crit. */
    public static FrozenDamageRoll tick(RandomGenerator random, float average, int bonus) {
        return FrozenDamageRoll.plain(FrozenDamageDice.near(average).plus(bonus).roll(false, dice(random)));
    }

    /** A saving throw: whether 1d20 plus {@code modifier} reaches {@code dc}. */
    public static boolean save(RandomGenerator random, int dc, int modifier) {
        return dice(random).nextInt(20) + 1 + modifier >= dc;
    }

    /** Tests: every roll comes from {@code source}, whoever makes it; null restores the real dice. */
    public static void useRandom(RandomGenerator source) {
        loaded = source;
    }

    private static RandomGenerator dice(RandomGenerator own) {
        RandomGenerator r = loaded;
        return r == null ? own : r;
    }
}
