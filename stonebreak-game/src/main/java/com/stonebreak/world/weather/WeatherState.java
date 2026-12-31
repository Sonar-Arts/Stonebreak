package com.stonebreak.world.weather;

import java.util.ArrayList;
import java.util.List;

/**
 * The world's weather clock, mode and zones. The server owns the authoritative
 * copy (ticked, persisted, synced); each client keeps one that free-runs between
 * syncs and converges on the server's clock the way {@code TimeOfDay} does.
 *
 * <p>The clock is monotonic weather time in seconds. It never wraps, because
 * it drives the cloud drift and a wrap would teleport every cloud.</p>
 *
 * <p>The mode is the weather of the whole world ({@code /weather <mode> world});
 * {@link WeatherZone}s ({@code /weather <mode>}) hold regions at their own mode
 * on top of it.</p>
 */
public final class WeatherState {

    /** A clock error past this snaps instead of converging (join, long stall). */
    static final double SNAP_THRESHOLD_SECONDS = 10.0;
    /** Fraction of a small clock error removed per sync. */
    private static final double CONVERGE_FRACTION = 0.25;
    /** Most zones a world keeps; placing another drops the oldest. */
    public static final int MAX_ZONES = 16;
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

    // Volatile: the server ticks these while the save thread snapshots them.
    private volatile double seconds;
    private volatile WeatherMode mode;
    private volatile float day = 0.25f;
    /** Immutable; replaced whole, so readers on other threads see a consistent list. */
    private volatile List<WeatherZone> zones;
    /** As {@link #zones}. */
    private volatile List<Supercell> supercells = List.of();

    public WeatherState(double seconds, WeatherMode mode) {
        this(seconds, mode, List.of());
    }

    public WeatherState(double seconds, WeatherMode mode, List<WeatherZone> zones) {
        this.seconds = Double.isNaN(PINNED_SECONDS) ? seconds : PINNED_SECONDS;
        this.mode = mode;
        this.zones = List.copyOf(zones);
    }

    public void advance(float deltaSeconds) {
        if (!Double.isNaN(PINNED_SECONDS)) {
            seconds = PINNED_SECONDS;
            return;
        }
        if (deltaSeconds > 0f) seconds += deltaSeconds;
    }

    /** Converges toward the server's clock; large errors snap. */
    public void nudgeTo(double serverSeconds) {
        if (!Double.isNaN(PINNED_SECONDS)) return;
        double delta = serverSeconds - seconds;
        seconds += Math.abs(delta) > SNAP_THRESHOLD_SECONDS ? delta : delta * CONVERGE_FRACTION;
    }

    public double seconds() {
        return seconds;
    }

    /**
     * Sets the clock outright: the main menu's preview of a saved world ran its clouds on the
     * client alone, and the server adopts that clock when the player resumes.
     */
    public void setSeconds(double seconds) {
        if (Double.isFinite(seconds) && Double.isNaN(PINNED_SECONDS)) {
            this.seconds = seconds;
        }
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
        return mode;
    }

    /** Sets the whole world's weather; every zone and called-up storm is lifted, so the new weather is seen everywhere. */
    public void setMode(WeatherMode mode) {
        this.mode = mode;
        this.zones = List.of();
        this.supercells = List.of();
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
        List<Supercell> next = new ArrayList<>(supercells);
        next.removeIf(s -> s.isOver(seconds));
        next.add(supercell);
        while (next.size() > MAX_SUPERCELLS) next.removeFirst();
        supercells = List.copyOf(next);
    }

    /** Lifts those standing in {@code zone}. */
    private void dispel(WeatherZone zone) {
        List<Supercell> next = new ArrayList<>(supercells);
        next.removeIf(s -> s.isOver(seconds) || s.isIn(zone, seconds));
        supercells = List.copyOf(next);
    }

    public List<WeatherZone> zones() {
        return zones;
    }

    /** Replaces the zones wholesale (a sync from the server). */
    public void setZones(List<WeatherZone> zones) {
        this.zones = List.copyOf(zones);
    }

    /**
     * Holds the region around {@code zone}'s centre at its mode. Zones whose
     * centres it covers are replaced, so re-running {@code /weather} in place
     * changes the weather instead of stacking zones.
     */
    public synchronized void placeZone(WeatherZone zone) {
        List<WeatherZone> next = new ArrayList<>(zones.size() + 1);
        for (WeatherZone z : zones) {
            if (!zone.covers(z.x(), z.z())) next.add(z);
        }
        next.add(zone);
        while (next.size() > MAX_ZONES) next.removeFirst();
        zones = List.copyOf(next);
        dispel(zone);
    }

    /** Lifts every zone that reaches ({@code x}, {@code z}); returns how many. */
    public synchronized int clearZonesAt(double x, double z) {
        List<WeatherZone> next = new ArrayList<>(zones.size());
        for (WeatherZone zone : zones) {
            if (!zone.covers(x, z)) next.add(zone);
        }
        int removed = zones.size() - next.size();
        zones = List.copyOf(next);
        dispel(new WeatherZone(x, z, WeatherZone.DEFAULT_RADIUS, WeatherMode.CLEAR));
        return removed;
    }
}
