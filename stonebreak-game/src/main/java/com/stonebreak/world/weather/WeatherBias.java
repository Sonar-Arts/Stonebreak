package com.stonebreak.world.weather;

/**
 * Offsets the weather applies to the raw cloud noise at a place: the regional
 * weather, {@link WeatherZone}s and the terrain's own effect all add up to one.
 *
 * @param coverage in [-1, 1]: -1 clears the sky, 1 overcasts it
 * @param wetness  added to each column's wetness noise, pushing types toward rain and storm
 * @param inversion in [0, 1]: how strong a lid of warm air caps the low clouds. A strong
 *                  one levels them into a deck of stratocumulus ({@link Inversion})
 * @param instability in [0, 1]: how readily warm air rises, the character of the day. Stable
 *                  air makes many small flat puffs on a low base, unstable air fewer, larger
 *                  and taller heaps on a high one ({@link CloudField#sizeMix})
 */
public record WeatherBias(float coverage, float wetness, float inversion, float instability) {

    /** Instability of an ordinary day. */
    public static final float ORDINARY_INSTABILITY = 0.5f;

    /** A bias on a day of {@link #ORDINARY_INSTABILITY}. */
    public WeatherBias(float coverage, float wetness, float inversion) {
        this(coverage, wetness, inversion, ORDINARY_INSTABILITY);
    }

    /**
     * This bias with {@code dCoverage} and {@code dWetness} added. The rest is kept:
     * terrain piles cloud up and steers it, but does not move the lid or change the air.
     */
    public WeatherBias plus(float dCoverage, float dWetness) {
        return new WeatherBias(coverage + dCoverage, wetness + dWetness, inversion, instability);
    }

    /** Moves this bias toward {@code target} by {@code t} in [0, 1]. */
    public WeatherBias lerp(WeatherBias target, float t) {
        return new WeatherBias(
                coverage + (target.coverage - coverage) * t,
                wetness + (target.wetness - wetness) * t,
                inversion + (target.inversion - inversion) * t,
                instability + (target.instability - instability) * t);
    }
}
