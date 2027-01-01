package com.stonebreak.world.weather;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.WeatherAbi;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.List;

/**
 * The world's weather clock, mode and zones, kept by libstonebreak ({@code sbg_weather}). The server owns the authoritative
 * copy (ticked, persisted, synced); each client keeps one that free-runs between
 * syncs and converges on the server's clock the way {@code TimeOfDay} does.
 *
 * <p>The clock is weather time in seconds. It never wraps, because
 * it drives the cloud drift and a wrap would teleport every cloud.</p>
 *
 * <p>The mode is the weather of the whole world ({@code /weather <mode> world});
 * {@link WeatherZone}s ({@code /weather <mode>}) hold regions at their own mode
 * on top of it. Any thread may use it: the server ticks it while the save thread writes it down.</p>
 */
public final class WeatherState {

    /** Most zones a world keeps; placing another drops the oldest. */
    public static final int MAX_ZONES = WeatherAbi.SBG_ZONES_MOST;
    /**
     * Dev hook: {@code -Dstonebreak.weatherclock=<seconds>} holds every weather clock (server and client) at that
     * time, so cloud A/B shots and benches see the identical sky run after run. NaN = free-running.
     */
    private static final double PINNED_SECONDS = pinned();

    private static double pinned() {
        String v = System.getProperty("stonebreak.weatherclock");
        if (v == null || v.isBlank()) return Double.NaN;
        try {
            return Double.parseDouble(v.trim());
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    /** {@code sbg_weather*}; it goes with this object. */
    private final MemorySegment weather;

    public WeatherState(double seconds, WeatherMode mode) {
        this(seconds, mode, List.of());
    }

    public WeatherState(double seconds, WeatherMode mode, List<WeatherZone> zones) {
        try (Scratch s = Scratch.open()) {
            MemorySegment made = WeatherAbi.sbg_weather_create(seconds, mode.ordinal(), WeatherZone.in(s, zones), zones.size(), PINNED_SECONDS);
            if (made.equals(MemorySegment.NULL)) throw new IllegalStateException(GameLibrary.error());
            weather = made.reinterpret(Arena.ofAuto(), WeatherAbi::sbg_weather_destroy);
        }
    }

    /** The {@code sbg_weather*}. */
    MemorySegment handle() {
        return weather;
    }

    public void advance(float deltaSeconds) {
        GameLibrary.check(WeatherAbi.sbg_weather_advance(weather, deltaSeconds));
    }

    /** Converges toward the server's clock; large errors snap. */
    public void nudgeTo(double serverSeconds) {
        GameLibrary.check(WeatherAbi.sbg_weather_follow(weather, serverSeconds));
    }

    public double seconds() {
        return WeatherAbi.sbg_weather_seconds(weather);
    }

    /**
     * Sets the clock outright: the main menu's preview of a saved world ran its clouds on the
     * client alone, and the server adopts that clock when the player resumes.
     */
    public void setSeconds(double seconds) {
        GameLibrary.check(WeatherAbi.sbg_weather_set_seconds(weather, seconds));
    }

    public WeatherMode mode() {
        return WeatherMode.byId(GameLibrary.check(WeatherAbi.sbg_weather_mode(weather)));
    }

    /** Sets the whole world's weather; every zone is lifted, so the new weather is seen everywhere. */
    public void setMode(WeatherMode mode) {
        GameLibrary.check(WeatherAbi.sbg_weather_set_mode(weather, mode.ordinal()));
    }

    public List<WeatherZone> zones() {
        try (Scratch s = Scratch.open()) {
            return WeatherZone.from(s, (out, cap) -> WeatherAbi.sbg_weather_zones(weather, out, cap));
        }
    }

    /** Replaces the zones wholesale (a sync from the server). */
    public void setZones(List<WeatherZone> zones) {
        try (Scratch s = Scratch.open()) {
            GameLibrary.check(WeatherAbi.sbg_weather_set_zones(weather, WeatherZone.in(s, zones), zones.size()));
        }
    }

    /**
     * Holds the region around {@code zone}'s centre at its mode. Zones whose
     * centres it covers are replaced, so re-running {@code /weather} in place
     * changes the weather instead of stacking zones.
     */
    public void placeZone(WeatherZone zone) {
        try (Scratch s = Scratch.open()) {
            GameLibrary.check(WeatherAbi.sbg_weather_place_zone(weather, WeatherZone.in(s, List.of(zone))));
        }
    }

    /** Lifts every zone that reaches ({@code x}, {@code z}); returns how many. */
    public int clearZonesAt(double x, double z) {
        return GameLibrary.check(WeatherAbi.sbg_weather_lift_zones(weather, x, z));
    }
}
