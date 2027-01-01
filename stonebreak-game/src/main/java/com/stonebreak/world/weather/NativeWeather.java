package com.stonebreak.world.weather;

import com.stonebreak.world.generation.NativeCubeGenerator;
import com.stonebreak.world.generation.abi.CloudsAbi;
import com.stonebreak.world.generation.abi.CloudsAbi.sbw_cloud_column;
import com.stonebreak.world.generation.abi.CloudsAbi.sbw_lightning_strike;
import com.stonebreak.world.generation.abi.CloudsAbi.sbw_weather_layout;
import com.stonebreak.world.generation.abi.CloudsAbi.sbw_weather_state;
import com.stonebreak.world.generation.abi.CloudsAbi.sbw_weather_summon;
import com.stonebreak.world.generation.abi.CloudsAbi.sbw_weather_zone;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * One world's clouds and weather, worked out by the native library ({@code stonebreak/clouds.h}, where every call is
 * documented; {@code native/src/weather/}). Marshalling only. Used by one thread at a time.
 */
public final class NativeWeather implements AutoCloseable {

    private static final ValueLayout.OfFloat F = ValueLayout.JAVA_FLOAT;

    /** What the game must know of the clouds' layout. */
    public static final Layout LAYOUT = layout();

    /** {@code sbw_weather_layout}. Winds are blocks a second, heights and the cell blocks. */
    public record Layout(double windX, double windZ, double epochSeconds, float slabBottom, float slabTop, float lowTop,
                         float rainBase, float leanX, float leanZ, float cell, int mapCells, int weatherSize,
                         int landCell, float calmTop) {

        /** Blocks at which every cloud and weather map repeats. */
        public int periodBlocks() {
            return Math.round(mapCells * cell);
        }
    }

    /**
     * Dev switch for captures: {@code -Dstonebreak.weather.inversion=<0..1>} holds the inversion (the sea of clouds) at
     * that strength everywhere.
     */
    private static final float FORCED_INVERSION =
            Float.parseFloat(System.getProperty("stonebreak.weather.inversion", "NaN"));

    /** {@code SBW_STORM_FLOATS}. */
    public static final int STORM_FLOATS = CloudsAbi.SBW_STORM_FLOATS;
    private static final int MAX_STRIKES = 16;

    private final Arena arena = Arena.ofShared();
    private final MemorySegment state = sbw_weather_state.allocate(arena);
    private final MemorySegment zones = arena.allocate(sbw_weather_zone.BYTES * WeatherState.MAX_ZONES, 8);
    private final MemorySegment summons = arena.allocate(sbw_weather_summon.BYTES * WeatherState.MAX_SUPERCELLS, 8);
    private final MemorySegment column = sbw_cloud_column.allocate(arena);
    private final MemorySegment span = arena.allocate(F, 2);
    private final MemorySegment strikes = arena.allocate(sbw_lightning_strike.BYTES * MAX_STRIKES, 8);
    private MemorySegment handle;

    public NativeWeather(long seed) {
        if (!NativeCubeGenerator.isAvailable()) {
            throw new IllegalStateException("libstonebreak_worldgen unavailable: " + NativeCubeGenerator.unavailableReason());
        }
        handle = CloudsAbi.sbw_weather_create(seed);
        if (!Float.isNaN(FORCED_INVERSION)) CloudsAbi.sbw_weather_force_inversion(handle, FORCED_INVERSION);
    }

    /** Advances the weather around the camera; {@code snap} brings all of it up to date at once. */
    public int update(WeatherState weather, double x, double z, float deltaSeconds, boolean snap) {
        return CloudsAbi.sbw_weather_update(live(), write(weather), x, z, deltaSeconds, snap ? 1 : 0);
    }

    /** What the ground gives the air over one cell of land ({@code landCell} blocks a side). */
    public void setLand(int cellX, int cellZ, LandClimate land) {
        CloudsAbi.sbw_weather_set_land(live(), cellX, cellZ, land.heat(), land.moisture(), land.swing());
    }

    /**
     * Copies the weather around the camera into two direct buffers of {@code weatherSize}² texels of 4 floats, and the
     * heights between which all its low cloud lies into {@code heights}.
     */
    public void texels(FloatBuffer first, FloatBuffer second, float[] heights) {
        CloudsAbi.sbw_weather_texels(live(), MemorySegment.ofBuffer(first), MemorySegment.ofBuffer(second), span);
        MemorySegment.copy(span, F, 0, heights, 0, 2);
    }

    /** The cloud over a world column near the camera, with the ground at {@code ground}. */
    public CloudColumn column(double x, double z, double seconds, float ground) {
        return column(MemorySegment.NULL, x, z, seconds, ground);
    }

    /** The cloud over a world column under {@code weather}, anywhere. */
    public CloudColumn column(WeatherState weather, double x, double z) {
        return column(write(weather), x, z, weather.seconds(), Float.NEGATIVE_INFINITY);
    }

    private CloudColumn column(MemorySegment weather, double x, double z, double seconds, float ground) {
        CloudsAbi.sbw_weather_column(live(), weather, x, z, seconds, ground, column);
        float cover = sbw_cloud_column.get_cover(column);
        return cover <= 0f ? CloudColumn.CLEAR
                : new CloudColumn(cover, sbw_cloud_column.get_base(column), sbw_cloud_column.get_top(column),
                        sbw_cloud_column.get_rain(column), sbw_cloud_column.get_storm(column));
    }

    /** Lightning with {@code from <= seconds < to} within {@code range} blocks of a world column. */
    public List<LightningStrike> strikesBetween(double from, double to, double x, double z, double range) {
        int n = CloudsAbi.sbw_weather_strikes(live(), from, to, x, z, range, strikes, MAX_STRIKES);
        if (n == 0) return List.of();
        List<LightningStrike> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            long at = i * sbw_lightning_strike.BYTES;
            out.add(new LightningStrike(sbw_lightning_strike.get_seconds(strikes, at), sbw_lightning_strike.get_x(strikes, at),
                    sbw_lightning_strike.get_z(strikes, at), sbw_lightning_strike.get_seed(strikes, at)));
        }
        return out;
    }

    /**
     * The storms within {@code range} blocks of a world column, supercells and then the nearest first, as many as fit into {@code out} (a
     * direct buffer) at {@link #STORM_FLOATS} each, as {@code cloud_storm.glsl} takes them; their places are relative to
     * the column.
     */
    public int storms(WeatherState weather, double x, double z, double range, FloatBuffer out) {
        return CloudsAbi.sbw_weather_storms(live(), write(weather), x, z, range, MemorySegment.ofBuffer(out),
                out.remaining() / STORM_FLOATS);
    }

    /** How dark a supercell's dry base makes the air below it over a world column near the camera, 0..1. */
    public float gloom(double x, double z) {
        return CloudsAbi.sbw_weather_gloom(live(), x, z);
    }

    /** Works out {@code size}² cells of an epoch's pattern on a thread, for {@link #fillPattern} to copy later. */
    public void preparePattern(long epoch, long cellX, long cellZ, int size) {
        CloudsAbi.sbw_weather_prepare_pattern(live(), epoch, cellX, cellZ, size);
    }

    /** Writes cells of an epoch's pattern (RGBA8, x fastest) into a direct buffer. */
    public void fillPattern(long epoch, long cellX, long cellZ, int width, int height, IntBuffer out) {
        CloudsAbi.sbw_weather_fill_pattern(live(), epoch, cellX, cellZ, width, height, MemorySegment.ofBuffer(out));
    }

    /**
     * Fills {@code rgb} with the sunlight on the clouds by height, from the slab's bottom to its top.
     *
     * @param sunY     height of the sun's direction
     * @param aerosol  the air's haze against a clear day's
     * @return whether the sun still lights the highest cloud
     */
    public static boolean sunlight(float sunY, float aerosol, float strength, float[] rgb) {
        try (Arena local = Arena.ofConfined()) {
            MemorySegment out = local.allocate(F, rgb.length);
            int lit = CloudsAbi.sbw_weather_sunlight(sunY, aerosol, strength, rgb.length / 3, out);
            MemorySegment.copy(out, F, 0, rgb, 0, rgb.length);
            return lit != 0;
        }
    }

    /** Writes {@code sbw_weather_state}. */
    private MemorySegment write(WeatherState weather) {
        List<WeatherZone> held = weather.zones();
        int count = Math.min(held.size(), WeatherState.MAX_ZONES);
        for (int i = 0; i < count; i++) {
            WeatherZone zone = held.get(i);
            long at = i * sbw_weather_zone.BYTES;
            sbw_weather_zone.set_x(zones, at, zone.x());
            sbw_weather_zone.set_z(zones, at, zone.z());
            sbw_weather_zone.set_radius(zones, at, zone.radius());
            sbw_weather_zone.set_mode(zones, at, zone.mode().ordinal());
        }
        List<Supercell> supercells = weather.supercells();
        int called = Math.min(supercells.size(), WeatherState.MAX_SUPERCELLS);
        for (int i = 0; i < called; i++) {
            Supercell s = supercells.get(i);
            long at = i * sbw_weather_summon.BYTES;
            sbw_weather_summon.set_born(summons, at, s.born());
            sbw_weather_summon.set_x(summons, at, s.x());
            sbw_weather_summon.set_z(summons, at, s.z());
            sbw_weather_summon.set_seed(summons, at, s.seed());
        }
        sbw_weather_state.set_seconds(state, weather.seconds());
        sbw_weather_state.set_zones(state, zones);
        sbw_weather_state.set_zone_count(state, count);
        sbw_weather_state.set_mode(state, weather.mode().ordinal());
        sbw_weather_state.set_day(state, weather.day());
        sbw_weather_state.set_summon_count(state, called);
        sbw_weather_state.set_summons(state, summons);
        return state;
    }

    private MemorySegment live() {
        if (handle == null) throw new IllegalStateException("this world's weather is closed");
        return handle;
    }

    @Override
    public void close() {
        if (handle == null) return;
        CloudsAbi.sbw_weather_destroy(handle);
        handle = null;
        arena.close();
    }

    private static Layout layout() {
        try (Arena local = Arena.ofConfined()) {
            MemorySegment out = sbw_weather_layout.allocate(local);
            CloudsAbi.sbw_weather_get_layout(out);
            return new Layout(sbw_weather_layout.get_wind_x(out), sbw_weather_layout.get_wind_z(out), sbw_weather_layout.get_epoch_seconds(out),
                    sbw_weather_layout.get_slab_bottom(out), sbw_weather_layout.get_slab_top(out), sbw_weather_layout.get_low_top(out),
                    sbw_weather_layout.get_rain_base(out), sbw_weather_layout.get_lean_x(out), sbw_weather_layout.get_lean_z(out),
                    sbw_weather_layout.get_cell(out), sbw_weather_layout.get_map_cells(out), sbw_weather_layout.get_weather_size(out),
                    sbw_weather_layout.get_land_cell(out), sbw_weather_layout.get_calm_top(out));
        }
    }
}
