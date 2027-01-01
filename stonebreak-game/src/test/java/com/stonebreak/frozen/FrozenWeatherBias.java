package com.stonebreak.frozen;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 */
public record FrozenWeatherBias(float coverage, float wetness, float inversion, float instability) {

    /** Instability of an ordinary day. */
    public static final float ORDINARY_INSTABILITY = 0.5f;

    /** A bias on a day of {@link #ORDINARY_INSTABILITY}. */
    public FrozenWeatherBias(float coverage, float wetness, float inversion) {
        this(coverage, wetness, inversion, ORDINARY_INSTABILITY);
    }

    /**
     * This bias with {@code dCoverage} and {@code dWetness} added. The rest is kept:
     * terrain piles cloud up and steers it, but does not move the lid or change the air.
     */
    public FrozenWeatherBias plus(float dCoverage, float dWetness) {
        return new FrozenWeatherBias(coverage + dCoverage, wetness + dWetness, inversion, instability);
    }

    /** Moves this bias toward {@code target} by {@code t} in [0, 1]. */
    public FrozenWeatherBias lerp(FrozenWeatherBias target, float t) {
        return new FrozenWeatherBias(
                coverage + (target.coverage - coverage) * t,
                wetness + (target.wetness - wetness) * t,
                inversion + (target.inversion - inversion) * t,
                instability + (target.instability - instability) * t);
    }
}
