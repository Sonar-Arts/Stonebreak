package com.stonebreak.gameplay;

import com.stonebreak.abi.ContentAbi.sbg_dice;
import com.stonebreak.abi.Dice;
import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.ItemsAbi;
import com.stonebreak.abi.Scratch;
import java.lang.foreign.MemorySegment;
import java.util.random.RandomGenerator;

/**
 * Tabletop damage dice, e.g. {@code 1d8+1}: {@code count} dice of {@code sides} sides plus a flat
 * {@code bonus}. A critical hit rolls the dice twice over; the bonus is added once either way.
 *
 * @param count how many dice; 0 = flat damage of {@code bonus}
 * @param sides sides per die, {@code >= 1} (ignored, and normalized to 1, when {@code count} is 0)
 * @param bonus flat damage added to the dice (a better material, say); may be negative
 */
public record DamageDice(int count, int sides, float bonus) {

    public DamageDice {
        try (Scratch s = Scratch.open()) {
            MemorySegment made = s.bytes(sbg_dice.BYTES);
            if (ItemsAbi.sbg_dice_make(count, sides, bonus, made) == GameAbi.SBG_ERROR) throw new IllegalArgumentException(GameLibrary.error());
            sides = sbg_dice.get_sides(made);
        }
    }

    private static DamageDice of(MemorySegment dice) {
        return new DamageDice(sbg_dice.get_count(dice), sbg_dice.get_sides(dice), sbg_dice.get_bonus(dice));
    }

    /** A {@code sbg_dice}. */
    public MemorySegment in(Scratch s) {
        MemorySegment dice = s.bytes(sbg_dice.BYTES);
        sbg_dice.set_count(dice, count);
        sbg_dice.set_sides(dice, sides);
        sbg_dice.set_bonus(dice, bonus);
        return dice;
    }

    /** Fixed damage: no dice, so nothing for a critical hit to double. */
    public static DamageDice flat(float damage) {
        return new DamageDice(0, 1, damage);
    }

    /** Reads {@link #toString()}'s notation: {@code 1d6}, {@code 2d4+1}, {@code 1d8-1}, or a plain number. */
    public static DamageDice parse(String notation) {
        try (Scratch s = Scratch.open()) {
            MemorySegment dice = s.bytes(sbg_dice.BYTES);
            if (ItemsAbi.sbg_dice_parse(s.of(notation), dice) == GameAbi.SBG_ERROR) throw new IllegalArgumentException(GameLibrary.error());
            return of(dice);
        }
    }

    /**
     * The dice nearest to an {@code average} that is computed rather than authored (a spell's): as few as can reach
     * it, all of one size from d4 to d12 and nothing flat ({@code 13 -> 2d12}, {@code 9.75 -> 2d8}). Anything above 0
     * rolls at least 1d4, however weak.
     */
    public static DamageDice near(float average) {
        try (Scratch s = Scratch.open()) {
            MemorySegment dice = s.bytes(sbg_dice.BYTES);
            ItemsAbi.sbg_dice_near(average, dice);
            return of(dice);
        }
    }

    public DamageDice plus(float extraBonus) {
        return new DamageDice(count, sides, bonus + extraBonus);
    }

    /** One roll; never below 0. */
    public float roll(boolean crit, RandomGenerator random) {
        try (Scratch s = Scratch.open()) {
            MemorySegment dice = in(s);
            return Dice.lend(random, chance -> ItemsAbi.sbg_dice_roll(dice, crit ? 1 : 0, chance));
        }
    }

    /** The most one roll can deal. */
    public float max(boolean crit) {
        try (Scratch s = Scratch.open()) {
            return ItemsAbi.sbg_dice_most(in(s), crit ? 1 : 0);
        }
    }

    public float average() {
        try (Scratch s = Scratch.open()) {
            return ItemsAbi.sbg_dice_average(in(s));
        }
    }

    @Override
    public String toString() {
        try (Scratch s = Scratch.open()) {
            MemorySegment dice = in(s);
            return s.text((out, cap) -> ItemsAbi.sbg_dice_text(dice, out, cap));
        }
    }
}
