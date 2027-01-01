package com.stonebreak.items.weapon;

import com.stonebreak.abi.Dice;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.ItemsAbi;
import com.stonebreak.abi.ItemsAbi.sbg_hit;
import com.stonebreak.abi.Scratch;
import com.stonebreak.gameplay.DamageDice;

import java.lang.foreign.MemorySegment;
import java.util.random.RandomGenerator;

/**
 * Where attacks roll their dice. Direct hits ({@link #attack}, {@link #spell}) may crit; damage that
 * lands over and over (burns, sprays, lingering areas) rolls through {@link #tick} and never does.
 * Every roll names whose dice they are: an entity's own ({@code Entity.random}), else a stream of its world
 * ({@link com.stonebreak.world.WorldRandom}).
 */
public final class CombatRolls {

    /** Chance for any attack, a player's or a mob's, to be a critical hit. */
    public static final float CRIT_CHANCE = ItemsAbi.SBG_CRIT_CHANCE;

    private static volatile RandomGenerator loaded;

    private CombatRolls() {
    }

    public static DamageRoll attack(RandomGenerator random, DamageDice dice) {
        return attack(random, dice, 0f);
    }

    /** An attack whose crit chance is {@code bonusCritChance} better than usual (1 = a sure crit). */
    public static DamageRoll attack(RandomGenerator random, DamageDice dice, float bonusCritChance) {
        return roll(random, (s, chance, hit) -> ItemsAbi.sbg_roll_attack(dice.in(s), bonusCritChance, chance, hit));
    }

    /** A spell's hit: the dice {@link DamageDice#near nearest} to {@code average}, plus a flat {@code bonus}. */
    public static DamageRoll spell(RandomGenerator random, float average, int bonus) {
        return roll(random, (_, chance, hit) -> ItemsAbi.sbg_roll_spell(average, bonus, chance, hit));
    }

    /** One of many repeating hits: rolled as a {@link #spell} is, never a crit. */
    public static DamageRoll tick(RandomGenerator random, float average, int bonus) {
        return roll(random, (_, chance, hit) -> ItemsAbi.sbg_roll_tick(average, bonus, chance, hit));
    }

    /** A saving throw: whether 1d20 plus {@code modifier} reaches {@code dc}. */
    public static boolean save(RandomGenerator random, int dc, int modifier) {
        return Dice.lend(dice(random), chance -> GameLibrary.check(ItemsAbi.sbg_roll_save(dc, modifier, chance))) != 0;
    }

    @FunctionalInterface
    private interface Roll {
        int into(Scratch s, MemorySegment chance, MemorySegment hit);
    }

    private static DamageRoll roll(RandomGenerator random, Roll roll) {
        try (Scratch s = Scratch.open()) {
            MemorySegment hit = s.bytes(sbg_hit.BYTES);
            Dice.lend(dice(random), chance -> GameLibrary.check(roll.into(s, chance, hit)));
            return new DamageRoll(sbg_hit.get_amount(hit), sbg_hit.get_crit(hit) != 0);
        }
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
