package com.stonebreak.world.weather;

/**
 * The world's weather setting, chosen with {@code /weather}. Fixed modes pin
 * the {@link WeatherBias}; {@link #AUTO} lets {@link CloudField#bias} wander it
 * over time so clear spells and storms come and go on their own.
 *
 * <p>Fair cloudy weather has a moderate inversion, but a weaker one than a stratocumulus deck
 * needs ({@link Inversion#ONSET}), so CLOUDY stays a sky of separate clouds. Rain and storms have
 * next to none, because their convection breaks it. The instability is the middle of what the
 * mode's days wander around ({@link CloudField#bias}).</p>
 */
public enum WeatherMode {
    //       coverage  wetness  inversion  instability
    CLEAR   (-1.00f,   -0.40f,  0.00f,     0.40f),
    CLOUDY  ( 0.25f,   -0.20f,  0.40f,     0.50f),
    RAIN    ( 0.55f,    0.05f,  0.10f,     0.40f),
    STORM   ( 0.75f,    0.30f,  0.05f,     0.80f),
    AUTO    ( 0.00f,    0.00f,  0.00f,     0.50f);

    private final WeatherBias fixedBias;

    WeatherMode(float coverage, float wetness, float inversion, float instability) {
        this.fixedBias = new WeatherBias(coverage, wetness, inversion, instability);
    }

    /** The bias this mode pins (its instability is a middle, see above); meaningless for {@link #AUTO}. */
    WeatherBias fixedBias() {
        return fixedBias;
    }

    private static final WeatherMode[] VALUES = values();

    /** Wire lookup by ordinal; unknown ids (a newer peer) fall back to {@link #AUTO}. */
    public static WeatherMode byId(int id) {
        return id >= 0 && id < VALUES.length ? VALUES[id] : AUTO;
    }

    /** Case-insensitive lookup for commands and saves; null when unknown. */
    public static WeatherMode parse(String name) {
        if (name == null) return null;
        for (WeatherMode m : values()) {
            if (m.name().equalsIgnoreCase(name.trim())) return m;
        }
        return null;
    }
}
