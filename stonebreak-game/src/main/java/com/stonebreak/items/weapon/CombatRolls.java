package com.stonebreak.items.weapon;

import com.stonebreak.gameplay.DamageDice;

import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;

/**
 * Where attacks roll their dice. Direct hits ({@link #attack}, {@link #spell}) may crit; damage that
 * lands over and over (burns, sprays, lingering areas) rolls through {@link #tick} and never does.
 */
public final class CombatRolls {

    /** Chance for any attack, a player's or a mob's, to be a critical hit. */
    public static final float CRIT_CHANCE = 0.10f;

    private static final Supplier<RandomGenerator> DEFAULT_RANDOM = ThreadLocalRandom::current;
    private static volatile Supplier<RandomGenerator> random = DEFAULT_RANDOM;

    private CombatRolls() {
    }

    public static DamageRoll attack(DamageDice dice) {
        return attack(dice, 0f);
    }

    /** An attack whose crit chance is {@code bonusCritChance} better than usual (1 = a sure crit). */
    public static DamageRoll attack(DamageDice dice, float bonusCritChance) {
        RandomGenerator r = random.get();
        boolean crit = r.nextFloat() < CRIT_CHANCE + bonusCritChance;
        return new DamageRoll(dice.roll(crit, r), crit);
    }

    /** A spell's hit: the dice {@link DamageDice#near nearest} to {@code average}, plus a flat {@code bonus}. */
    public static DamageRoll spell(float average, int bonus) {
        return attack(DamageDice.near(average).plus(bonus));
    }

    /** One of many repeating hits: rolled as a {@link #spell} is, never a crit. */
    public static DamageRoll tick(float average, int bonus) {
        return DamageRoll.plain(DamageDice.near(average).plus(bonus).roll(false, random.get()));
    }

    /** A saving throw: whether 1d20 plus {@code modifier} reaches {@code dc}. */
    public static boolean save(int dc, int modifier) {
        return random.get().nextInt(20) + 1 + modifier >= dc;
    }

    /** Tests: rolls come from {@code source}; null restores the real dice. */
    public static void useRandom(RandomGenerator source) {
        random = source == null ? DEFAULT_RANDOM : () -> source;
    }
}
