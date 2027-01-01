package com.stonebreak.world;

import com.stonebreak.abi.WeatherAbi;

/**
 * How thick the Shade's night fog is, as a number gameplay can ask for. The fog is drawn by
 * the client ({@code ShadeFog}), but whether it has rolled in is a matter of the sun alone, so the
 * server's mobs and spawner read the same curve (libstonebreak's, {@code sbg_night_fog}) from the same clock.
 */
public final class ShadeNight {

    private ShadeNight() {}

    /**
     * How formed the fog is with the sun at height {@code sunY} (sin of its elevation):
     * 0 by day, rising to 1 as the sun sinks below the horizon, and back at dawn.
     */
    public static float fogStrength(float sunY) {
        return WeatherAbi.sbg_night_fog(sunY);
    }

    /** {@link #fogStrength(float)} for the sun of {@code time}. */
    public static float fogStrength(TimeOfDay time) {
        return time == null ? 0f : fogStrength(time.sky().sunY());
    }
}
