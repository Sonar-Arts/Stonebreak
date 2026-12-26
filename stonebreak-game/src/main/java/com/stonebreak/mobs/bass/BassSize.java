package com.stonebreak.mobs.bass;

import com.stonebreak.player.PlayerConstants;

import java.util.random.RandomGenerator;

/**
 * How long a bass is, nose to tail in blocks, and everything that follows from it. Every fish has a
 * size of its own; its health and both its speeds run smoothly from the smallest fish to the largest.
 *
 * @param length blocks, always within {@link #MIN}..{@link #MAX}
 */
public record BassSize(float length) {

    public static final float MIN = 0.35f;
    public static final float MAX = 1.0f;

    private static final float MIN_CON = 1f;
    private static final float MAX_CON = 3f;
    /** Pottering about, in blocks per second: a body length or so. */
    private static final float MIN_CRUISE = 0.7f;
    private static final float MAX_CRUISE = 1.2f;
    /**
     * Bolting, in blocks per second. Even the smallest outswims any player: a sprinting swimmer makes
     * 3, and 5.5 with every speed bonus in the game at once.
     */
    private static final float MIN_BOLT = 5.8f;
    private static final float MAX_BOLT = 7.0f;

    public BassSize {
        length = length >= MIN ? Math.min(length, MAX) : MIN; // NaN reads as the smallest
    }

    public static BassSize random(RandomGenerator random) {
        return new BassSize(MIN + random.nextFloat() * (MAX - MIN));
    }

    public float maxHealth() {
        return between(MIN_CON, MAX_CON) * PlayerConstants.HEALTH_PER_CON_POINT;
    }

    public float cruiseSpeed() {
        return between(MIN_CRUISE, MAX_CRUISE);
    }

    public float boltSpeed() {
        return between(MIN_BOLT, MAX_BOLT);
    }

    /** {@code small} for the smallest fish, {@code large} for the largest, in proportion between. */
    private float between(float small, float large) {
        return small + (large - small) * (length - MIN) / (MAX - MIN);
    }
}
