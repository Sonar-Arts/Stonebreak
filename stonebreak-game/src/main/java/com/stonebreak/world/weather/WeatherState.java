package com.stonebreak.world.weather;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.WeatherAbi;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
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
 * on top of it. The hour and the {@link Supercell}s players called up are kept here beside it. Any thread may use it: the server ticks it while the save thread writes it down.</p>
 */
public final class WeatherState {

    /** Most zones a world keeps; placing another drops the oldest. */
    public static final int MAX_ZONES = WeatherAbi.SBG_ZONES_MOST;
    /** Most called-up supercells a world keeps. */
    public static final int MAX_SUPERCELLS = 4;
    /**
     * Dev hook: {@code -Dstonebreak.weatherclock=<seconds>} holds every weather clock (server and client) at that
     * time, so cloud A/B shots and benches see the identical sky run after run. NaN = free-running.
     */
    private static final double PINNED_SECONDS = pinned();

    /** Whether the clock is held ({@code stonebreak.weatherclock}): a change of weather then shows at once too. */
    static boolean isPinned() {
        return !Double.isNaN(PINNED_SECONDS);
    }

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
    // Volatile: the server ticks these while the save thread snapshots them.
    private volatile float day = 0.25f;
    /** Immutable; replaced whole, so readers on other threads see a consistent list. */
    private volatile List<Supercell> supercells = List.of();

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

    /** The hour, which clouds and storms follow: 0 at dawn, 0.25 at noon ({@code TimeOfDay.getNormalizedTime}). */
    public float day() {
        return day;
    }

    /** Follows the world's day clock, which is saved and synced on its own. */
    public void setDay(float day) {
        this.day = day;
    }

    public WeatherMode mode() {
        return WeatherMode.byId(GameLibrary.check(WeatherAbi.sbg_weather_mode(weather)));
    }

    /** Sets the whole world's weather; every zone and called-up storm is lifted, so the new weather is seen everywhere. */
    public void setMode(WeatherMode mode) {
        GameLibrary.check(WeatherAbi.sbg_weather_set_mode(weather, mode.ordinal()));
        supercells = List.of();
    }

    /** The supercells players called up that are still alive. */
    public List<Supercell> supercells() {
        return supercells;
    }

    /** Replaces them wholesale (a sync from the server, a save). */
    public void setSupercells(List<Supercell> supercells) {
        this.supercells = List.copyOf(supercells);
    }

    /** Adds one, and forgets those that are over; past {@link #MAX_SUPERCELLS} the oldest goes. */
    public synchronized void summon(Supercell supercell) {
        double now = seconds();
        List<Supercell> next = new ArrayList<>(supercells);
        next.removeIf(s -> s.isOver(now));
        next.add(supercell);
        while (next.size() > MAX_SUPERCELLS) next.removeFirst();
        supercells = List.copyOf(next);
    }

    /** Lifts those standing in {@code zone}. */
    private synchronized void dispel(WeatherZone zone) {
        double now = seconds();
        List<Supercell> next = new ArrayList<>(supercells);
        next.removeIf(s -> s.isOver(now) || s.isIn(zone, now));
        supercells = List.copyOf(next);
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
        dispel(zone);
    }

    /** Lifts every zone that reaches ({@code x}, {@code z}); returns how many. */
    public int clearZonesAt(double x, double z) {
        int lifted = GameLibrary.check(WeatherAbi.sbg_weather_lift_zones(weather, x, z));
        dispel(new WeatherZone(x, z, WeatherZone.DEFAULT_RADIUS, WeatherMode.CLEAR));
        return lifted;
    }
}
