package com.stonebreak.frozen;


import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.random.RandomGenerator;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public record FrozenDamageDice(int count, int sides, float bonus) {

    private static final Pattern NOTATION =
            Pattern.compile("(?:(\\d{1,3})d(\\d{1,4}))?\\s*([+-]?\\s*\\d+(?:\\.\\d+)?)?");
    private static final int SMALLEST_DIE = 4, BIGGEST_DIE = 12;

    public FrozenDamageDice {
        if (count < 0 || (count > 0 && sides < 1)) {
            throw new IllegalArgumentException("invalid dice " + count + "d" + sides);
        }
        if (!Float.isFinite(bonus) || (count == 0 && bonus < 0f)) {
            throw new IllegalArgumentException("invalid flat damage " + bonus);
        }
        if (count == 0) {
            sides = 1;
        }
    }

    /** Fixed damage: no dice, so nothing for a critical hit to double. */
    public static FrozenDamageDice flat(float damage) {
        return new FrozenDamageDice(0, 1, damage);
    }

    /** Reads {@link #toString()}'s notation: {@code 1d6}, {@code 2d4+1}, {@code 1d8-1}, or a plain number. */
    public static FrozenDamageDice parse(String notation) {
        String text = notation == null ? "" : notation.trim().toLowerCase(Locale.ROOT);
        Matcher m = NOTATION.matcher(text);
        if (text.isEmpty() || !m.matches() || (m.group(1) != null && m.group(3) != null
                && Character.isDigit(m.group(3).charAt(0)))) {
            throw new IllegalArgumentException("not dice (expected e.g. 1d8+1): '" + notation + "'");
        }
        float bonus = m.group(3) == null ? 0f : Float.parseFloat(m.group(3).replace(" ", ""));
        return m.group(1) == null ? flat(bonus)
                : new FrozenDamageDice(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), bonus);
    }

    /**
     * The dice nearest to an {@code average} that is computed rather than authored (a spell's): as few as can reach
     * it, all of one size from d4 to d12 and nothing flat ({@code 13 -> 2d12}, {@code 9.75 -> 2d8}). Anything above 0
     * rolls at least 1d4, however weak.
     */
    public static FrozenDamageDice near(float average) {
        if (!(average > 0f)) {
            return flat(0f);
        }
        float biggest = (1 + BIGGEST_DIE) / 2f;
        int count = Math.max(1, (int) Math.ceil(average / biggest - 1e-3f));
        float sides = 2f * average / count - 1f;
        return new FrozenDamageDice(count, Math.clamp(2 * Math.round(sides / 2f), SMALLEST_DIE, BIGGEST_DIE), 0f);
    }

    public FrozenDamageDice plus(float extraBonus) {
        return new FrozenDamageDice(count, sides, bonus + extraBonus);
    }

    /** One roll; never below 0. */
    public float roll(boolean crit, RandomGenerator random) {
        float total = bonus;
        for (int i = diceRolled(crit); i > 0; i--) {
            total += 1 + random.nextInt(sides);
        }
        return Math.max(0f, total);
    }

    /** The most one roll can deal. */
    public float max(boolean crit) {
        return Math.max(0f, diceRolled(crit) * sides + bonus);
    }

    public float average() {
        return count * (1 + sides) / 2f + bonus;
    }

    private int diceRolled(boolean crit) {
        return crit ? count * 2 : count;
    }

    @Override
    public String toString() {
        if (count == 0) {
            return number(bonus);
        }
        String dice = count + "d" + sides;
        return bonus == 0f ? dice : dice + (bonus > 0f ? "+" : "-") + number(Math.abs(bonus));
    }

    private static String number(float value) {
        return value == Math.rint(value) ? String.valueOf((int) value) : String.valueOf(value);
    }
}
