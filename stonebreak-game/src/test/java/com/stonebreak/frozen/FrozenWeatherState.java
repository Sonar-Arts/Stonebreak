package com.stonebreak.frozen;

import java.util.ArrayList;
import java.util.List;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 */
public final class FrozenWeatherState {

    /** A clock error past this snaps instead of converging (join, long stall). */
    public static final double SNAP_THRESHOLD_SECONDS = 10.0;
    /** Fraction of a small clock error removed per sync. */
    private static final double CONVERGE_FRACTION = 0.25;
    /** Most zones a world keeps; placing another drops the oldest. */
    public static final int MAX_ZONES = 16;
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

    // Volatile: the server ticks these while the save thread snapshots them.
    private volatile double seconds;
    private volatile FrozenWeatherMode mode;
    /** Immutable; replaced whole, so readers on other threads see a consistent list. */
    private volatile List<FrozenWeatherZone> zones;

    public FrozenWeatherState(double seconds, FrozenWeatherMode mode) {
        this(seconds, mode, List.of());
    }

    public FrozenWeatherState(double seconds, FrozenWeatherMode mode, List<FrozenWeatherZone> zones) {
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

    public FrozenWeatherMode mode() {
        return mode;
    }

    /** Sets the whole world's weather; every zone is lifted, so the new weather is seen everywhere. */
    public void setMode(FrozenWeatherMode mode) {
        this.mode = mode;
        this.zones = List.of();
    }

    public List<FrozenWeatherZone> zones() {
        return zones;
    }

    /** Replaces the zones wholesale (a sync from the server). */
    public void setZones(List<FrozenWeatherZone> zones) {
        this.zones = List.copyOf(zones);
    }

    /**
     * Holds the region around {@code zone}'s centre at its mode. Zones whose
     * centres it covers are replaced, so re-running {@code /weather} in place
     * changes the weather instead of stacking zones.
     */
    public synchronized void placeZone(FrozenWeatherZone zone) {
        List<FrozenWeatherZone> next = new ArrayList<>(zones.size() + 1);
        for (FrozenWeatherZone z : zones) {
            if (!zone.covers(z.x(), z.z())) next.add(z);
        }
        next.add(zone);
        while (next.size() > MAX_ZONES) next.removeFirst();
        zones = List.copyOf(next);
    }

    /** Lifts every zone that reaches ({@code x}, {@code z}); returns how many. */
    public synchronized int clearZonesAt(double x, double z) {
        List<FrozenWeatherZone> next = new ArrayList<>(zones.size());
        for (FrozenWeatherZone zone : zones) {
            if (!zone.covers(x, z)) next.add(zone);
        }
        int removed = zones.size() - next.size();
        zones = List.copyOf(next);
        return removed;
    }
}
