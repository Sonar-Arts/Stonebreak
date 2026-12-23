package com.stonebreak.items.weapon;

import java.util.random.RandomGenerator;

/** Predictable dice for tests: every die shows the same face and every attack crits, or none does. */
public final class FixedRolls implements RandomGenerator {

    private final int face;
    private final boolean crit;

    private FixedRolls(int face, boolean crit) {
        this.face = face;
        this.crit = crit;
    }

    /** Every die shows {@code face} (or its highest, when it has fewer sides) until {@link #restore()}. */
    public static void install(int face, boolean crit) {
        CombatRolls.useRandom(new FixedRolls(face, crit));
    }

    /** What the dice of a spell or tick averaging {@code damage} come to while every die shows {@code face}. */
    public static float rolled(float damage, int face) {
        return com.stonebreak.gameplay.DamageDice.near(damage).roll(false, new FixedRolls(face, false));
    }

    public static void restore() {
        CombatRolls.useRandom(null);
    }

    @Override
    public int nextInt(int sides) {
        return Math.min(face, sides) - 1;
    }

    @Override
    public float nextFloat() {
        return crit ? 0f : 0.9999f;
    }

    @Override
    public long nextLong() {
        throw new UnsupportedOperationException("attacks roll ints and floats only");
    }
}
