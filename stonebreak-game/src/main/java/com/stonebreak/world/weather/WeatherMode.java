package com.stonebreak.world.weather;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.WeatherAbi;
import com.stonebreak.abi.WeatherAbi.sbg_bias;

import java.lang.foreign.MemorySegment;

/**
 * The world's weather setting, chosen with {@code /weather}. Fixed modes pin
 * the {@link WeatherBias}; {@link #AUTO} wanders
 * over time so clear spells and storms come and go on their own. In the order of {@code SBG_WEATHER_CLEAR ..}.
 */
public enum WeatherMode {
    CLEAR, CLOUDY, RAIN, STORM, AUTO;

    private static final WeatherMode[] VALUES = values();

    /** The bias this mode pins; its instability is the middle of what its days wander around. Meaningless for {@link #AUTO}. */
    WeatherBias fixedBias() {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(sbg_bias.BYTES);
            GameLibrary.check(WeatherAbi.sbg_weather_mode_bias(ordinal(), out));
            return WeatherBias.of(out);
        }
    }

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
