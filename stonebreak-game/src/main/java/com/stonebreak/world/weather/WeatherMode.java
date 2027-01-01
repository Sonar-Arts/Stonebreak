package com.stonebreak.world.weather;

import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.WeatherAbi;

/**
 * The world's weather setting, chosen with {@code /weather}. What each makes of the sky is in the native
 * {@code CloudField::modeClimate}, which knows them by ordinal; {@link #AUTO} lets clear spells, rain and storms come
 * and go on their own. In the order of {@code SBG_WEATHER_CLEAR ..}.
 */
public enum WeatherMode {
    CLEAR, CLOUDY, RAIN, STORM, AUTO;

    private static final WeatherMode[] VALUES = values();

    /** Wire lookup by ordinal; unknown ids (a newer peer) fall back to {@link #AUTO}. */
    public static WeatherMode byId(int id) {
        return id >= 0 && id < VALUES.length ? VALUES[id] : AUTO;
    }

    /** Case-insensitive lookup for commands and saves; null when unknown. */
    public static WeatherMode parse(String name) {
        try (Scratch s = Scratch.open()) {
            int mode = WeatherAbi.sbg_weather_mode_parse(s.of(name));
            return mode < 0 ? null : VALUES[mode];
        }
    }
}
