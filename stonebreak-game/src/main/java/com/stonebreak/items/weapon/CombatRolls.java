package com.stonebreak.items.weapon;

import com.stonebreak.gameplay.DamageDice;

import java.util.random.RandomGenerator;

/**
 * Where attacks roll their dice. Direct hits ({@link #attack}, {@link #spell}) may crit; damage that
 * lands over and over (burns, sprays, lingering areas) rolls through {@link #tick} and never does.
 * Every roll names whose dice they are: an entity's own ({@code Entity.random}), else a stream of its world
 * ({@link com.stonebreak.world.WorldRandom}).
 */
public final class CombatRolls {

    /** Chance for any attack, a player's or a mob's, to be a critical hit. */
    public static final float CRIT_CHANCE = 0.10f;

    private static volatile RandomGenerator loaded;

    private CombatRolls() {
    }

    public static DamageRoll attack(RandomGenerator random, DamageDice dice) {
        return attack(random, dice, 0f);
    }

    /** An attack whose crit chance is {@code bonusCritChance} better than usual (1 = a sure crit). */
    public static DamageRoll attack(RandomGenerator random, DamageDice dice, float bonusCritChance) {
        RandomGenerator r = dice(random);
        boolean crit = r.nextFloat() < CRIT_CHANCE + bonusCritChance;
        return new DamageRoll(dice.roll(crit, r), crit);
    }

    /** A spell's hit: the dice {@link DamageDice#near nearest} to {@code average}, plus a flat {@code bonus}. */
    public static DamageRoll spell(RandomGenerator random, float average, int bonus) {
        return attack(random, DamageDice.near(average).plus(bonus));
    }

    /** One of many repeating hits: rolled as a {@link #spell} is, never a crit. */
    public static DamageRoll tick(RandomGenerator random, float average, int bonus) {
        return DamageRoll.plain(DamageDice.near(average).plus(bonus).roll(false, dice(random)));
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
