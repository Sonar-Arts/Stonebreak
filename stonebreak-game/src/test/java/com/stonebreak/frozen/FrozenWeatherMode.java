package com.stonebreak.frozen;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 */
public enum FrozenWeatherMode {
    //       coverage  wetness  inversion  instability
    CLEAR   (-1.00f,   -0.40f,  0.00f,     0.40f),
    CLOUDY  ( 0.25f,   -0.20f,  0.40f,     0.50f),
    RAIN    ( 0.55f,    0.05f,  0.10f,     0.40f),
    STORM   ( 0.75f,    0.30f,  0.05f,     0.80f),
    AUTO    ( 0.00f,    0.00f,  0.00f,     0.50f);

    private final FrozenWeatherBias fixedBias;

    FrozenWeatherMode(float coverage, float wetness, float inversion, float instability) {
        this.fixedBias = new FrozenWeatherBias(coverage, wetness, inversion, instability);
    }

    /** The bias this mode pins (its instability is a middle, see above); meaningless for {@link #AUTO}. */
    public FrozenWeatherBias fixedBias() {
        return fixedBias;
    }

    private static final FrozenWeatherMode[] VALUES = values();

    /** Wire lookup by ordinal; unknown ids (a newer peer) fall back to {@link #AUTO}. */
    public static FrozenWeatherMode byId(int id) {
        return id >= 0 && id < VALUES.length ? VALUES[id] : AUTO;
    }

    /** Case-insensitive lookup for commands and saves; null when unknown. */
    public static FrozenWeatherMode parse(String name) {
        if (name == null) return null;
        for (FrozenWeatherMode m : values()) {
            if (m.name().equalsIgnoreCase(name.trim())) return m;
        }
        return null;
    }
}
