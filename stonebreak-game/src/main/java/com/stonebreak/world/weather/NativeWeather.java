package com.stonebreak.world.weather;

import com.stonebreak.world.generation.NativeCubeGenerator;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * One world's clouds and weather, worked out by the native library ({@code stonebreak/weather.h}, where every call is
 * documented; {@code native/src/weather/}). Marshalling only. Used by one thread at a time.
 */
public final class NativeWeather implements AutoCloseable {

    private static final ValueLayout.OfInt I = ValueLayout.JAVA_INT;
    private static final ValueLayout.OfLong J = ValueLayout.JAVA_LONG;
    private static final ValueLayout.OfFloat F = ValueLayout.JAVA_FLOAT;
    private static final ValueLayout.OfDouble D = ValueLayout.JAVA_DOUBLE;
    private static final ValueLayout A = ValueLayout.ADDRESS;

    private static final MethodHandle CREATE = down("create", FunctionDescriptor.of(A, J));
    private static final MethodHandle DESTROY = down("destroy", FunctionDescriptor.ofVoid(A));
    private static final MethodHandle FORCE_INVERSION = down("force_inversion", FunctionDescriptor.ofVoid(A, F));
    private static final MethodHandle UPDATE = down("update", FunctionDescriptor.of(I, A, A, D, D, F, I));
    private static final MethodHandle SET_LAND = down("set_land", FunctionDescriptor.ofVoid(A, I, I, F, F, F));
    private static final MethodHandle TEXELS = down("texels", FunctionDescriptor.ofVoid(A, A, A, A));
    private static final MethodHandle COLUMN = down("column", FunctionDescriptor.ofVoid(A, A, D, D, D, F, A));
    private static final MethodHandle STRIKES = down("strikes", FunctionDescriptor.of(I, A, D, D, D, D, D, A, I));
    private static final MethodHandle GLOOM = down("gloom", FunctionDescriptor.of(F, A, D, D));
    private static final MethodHandle STORMS = down("storms", FunctionDescriptor.of(I, A, A, D, D, D, A, I));
    private static final MethodHandle PREPARE_PATTERN = down("prepare_pattern", FunctionDescriptor.ofVoid(A, J, J, J, I));
    private static final MethodHandle FILL_PATTERN = down("fill_pattern", FunctionDescriptor.ofVoid(A, J, J, J, I, I, A));
    private static final MethodHandle SUNLIGHT = down("sunlight", FunctionDescriptor.of(I, F, F, F, I, A));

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
    public static final int STORM_FLOATS = 60;
    private static final int MAX_STRIKES = 16;
    private static final long STRIKE_BYTES = 32, ZONE_BYTES = 24, SUMMON_BYTES = 32;
    private static final long ZONES_AT = 64, SUMMONS_AT = ZONES_AT + WeatherState.MAX_ZONES * ZONE_BYTES,
            COLUMN_AT = SUMMONS_AT + WeatherState.MAX_SUPERCELLS * SUMMON_BYTES;

    private final Arena arena = Arena.ofShared();
    /** The state (its zones at {@link #ZONES_AT}), then a column. */
    private final MemorySegment scratch = arena.allocate(COLUMN_AT + 32, 8);
    private final MemorySegment strikes = arena.allocate(MAX_STRIKES * STRIKE_BYTES, 8);
    private MemorySegment handle;

    public NativeWeather(long seed) {
        try {
            handle = (MemorySegment) CREATE.invokeExact(seed);
            if (!Float.isNaN(FORCED_INVERSION)) FORCE_INVERSION.invokeExact(handle, FORCED_INVERSION);
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    /** Advances the weather around the camera; {@code snap} brings all of it up to date at once. */
    public int update(WeatherState state, double x, double z, float deltaSeconds, boolean snap) {
        try {
            return (int) UPDATE.invokeExact(live(), write(state), x, z, deltaSeconds, snap ? 1 : 0);
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    /** What the ground gives the air over one cell of land ({@code landCell} blocks a side). */
    public void setLand(int cellX, int cellZ, LandClimate land) {
        try {
            SET_LAND.invokeExact(live(), cellX, cellZ, land.heat(), land.moisture(), land.swing());
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    /**
     * Copies the weather around the camera into two direct buffers of {@code weatherSize}² texels of 4 floats, and the
     * heights between which all its low cloud lies into {@code span}.
     */
    public void texels(FloatBuffer first, FloatBuffer second, float[] span) {
        MemorySegment heights = scratch.asSlice(COLUMN_AT);
        try {
            TEXELS.invokeExact(live(), MemorySegment.ofBuffer(first), MemorySegment.ofBuffer(second), heights);
        } catch (Throwable t) {
            throw rethrow(t);
        }
        MemorySegment.copy(heights, F, 0, span, 0, 2);
    }

    /** The cloud over a world column near the camera, with the ground at {@code ground}. */
    public CloudColumn column(double x, double z, double seconds, float ground) {
        return column(MemorySegment.NULL, x, z, seconds, ground);
    }

    /** The cloud over a world column under {@code state}, anywhere. */
    public CloudColumn column(WeatherState state, double x, double z) {
        return column(write(state), x, z, state.seconds(), Float.NEGATIVE_INFINITY);
    }

    private CloudColumn column(MemorySegment state, double x, double z, double seconds, float ground) {
        MemorySegment out = scratch.asSlice(COLUMN_AT);
        try {
            COLUMN.invokeExact(live(), state, x, z, seconds, ground, out);
        } catch (Throwable t) {
            throw rethrow(t);
        }
        float cover = out.get(F, 0);
        return cover <= 0f ? CloudColumn.CLEAR
                : new CloudColumn(cover, out.get(F, 4), out.get(F, 8), out.get(F, 12), out.get(F, 16));
    }

    /** Lightning with {@code from <= seconds < to} within {@code range} blocks of a world column. */
    public List<LightningStrike> strikesBetween(double from, double to, double x, double z, double range) {
        try {
            int n = (int) STRIKES.invokeExact(live(), from, to, x, z, range, strikes, MAX_STRIKES);
            if (n == 0) return List.of();
            List<LightningStrike> out = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                long at = i * STRIKE_BYTES;
                out.add(new LightningStrike(strikes.get(D, at), strikes.get(D, at + 8), strikes.get(D, at + 16),
                        strikes.get(J, at + 24)));
            }
            return out;
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    /**
     * The storms within {@code range} blocks of a world column, supercells and then the nearest first, as many as fit into {@code out} (a
     * direct buffer) at {@link #STORM_FLOATS} each, as {@code cloud_storm.glsl} takes them; their places are relative to
     * the column.
     */
    public int storms(WeatherState state, double x, double z, double range, FloatBuffer out) {
        try {
            return (int) STORMS.invokeExact(live(), write(state), x, z, range, MemorySegment.ofBuffer(out),
                    out.remaining() / STORM_FLOATS);
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    /** How dark a supercell's dry base makes the air below it over a world column near the camera, 0..1. */
    public float gloom(double x, double z) {
        try {
            return (float) GLOOM.invokeExact(live(), x, z);
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    /** Works out {@code size}² cells of an epoch's pattern on a thread, for {@link #fillPattern} to copy later. */
    public void preparePattern(long epoch, long cellX, long cellZ, int size) {
        try {
            PREPARE_PATTERN.invokeExact(live(), epoch, cellX, cellZ, size);
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    /** Writes cells of an epoch's pattern (RGBA8, x fastest) into a direct buffer. */
    public void fillPattern(long epoch, long cellX, long cellZ, int width, int height, IntBuffer out) {
        try {
            FILL_PATTERN.invokeExact(live(), epoch, cellX, cellZ, width, height, MemorySegment.ofBuffer(out));
        } catch (Throwable t) {
            throw rethrow(t);
        }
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
            MemorySegment out = local.allocate(4L * rgb.length, 4);
            int lit = (int) SUNLIGHT.invokeExact(sunY, aerosol, strength, rgb.length / 3, out);
            MemorySegment.copy(out, F, 0, rgb, 0, rgb.length);
            return lit != 0;
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    /** Writes {@code sbw_weather_state}. */
    private MemorySegment write(WeatherState state) {
        List<WeatherZone> zones = state.zones();
        int count = Math.min(zones.size(), WeatherState.MAX_ZONES);
        for (int i = 0; i < count; i++) {
            WeatherZone zone = zones.get(i);
            long at = ZONES_AT + i * ZONE_BYTES;
            scratch.set(D, at, zone.x());
            scratch.set(D, at + 8, zone.z());
            scratch.set(F, at + 16, zone.radius());
            scratch.set(I, at + 20, zone.mode().ordinal());
        }
        scratch.set(D, 0, state.seconds());
        scratch.set(ValueLayout.ADDRESS, 8, scratch.asSlice(ZONES_AT));
        scratch.set(I, 16, count);
        scratch.set(I, 20, state.mode().ordinal());
        scratch.set(F, 24, state.day());
        List<Supercell> supercells = state.supercells();
        int summons = Math.min(supercells.size(), WeatherState.MAX_SUPERCELLS);
        for (int i = 0; i < summons; i++) {
            Supercell s = supercells.get(i);
            long at = SUMMONS_AT + i * SUMMON_BYTES;
            scratch.set(D, at, s.born());
            scratch.set(D, at + 8, s.x());
            scratch.set(D, at + 16, s.z());
            scratch.set(J, at + 24, s.seed());
        }
        scratch.set(I, 28, summons);
        scratch.set(ValueLayout.ADDRESS, 32, scratch.asSlice(SUMMONS_AT));
        return scratch;
    }

    private MemorySegment live() {
        if (handle == null) throw new IllegalStateException("this world's weather is closed");
        return handle;
    }

    @Override
    public void close() {
        if (handle == null) return;
        MemorySegment h = handle;
        handle = null;
        try {
            DESTROY.invokeExact(h);
        } catch (Throwable t) {
            throw rethrow(t);
        }
        arena.close();
    }

    private static Layout layout() {
        try (Arena local = Arena.ofConfined()) {
            MemorySegment out = local.allocate(72, 8);
            down("get_layout", FunctionDescriptor.ofVoid(A)).invokeExact(out);
            return new Layout(out.get(D, 0), out.get(D, 8), out.get(D, 16), out.get(F, 24), out.get(F, 28), out.get(F, 32),
                    out.get(F, 36), out.get(F, 40), out.get(F, 44), out.get(F, 48), out.get(I, 52), out.get(I, 56),
                    out.get(I, 60), out.get(F, 64));
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    private static MethodHandle down(String name, FunctionDescriptor type) {
        SymbolLookup symbols = NativeCubeGenerator.symbols();
        return Linker.nativeLinker().downcallHandle(symbols.find("sbw_weather_" + name)
                .orElseThrow(() -> new IllegalStateException("missing native symbol sbw_weather_" + name)), type);
    }

    private static RuntimeException rethrow(Throwable t) {
        if (t instanceof RuntimeException e) return e;
        if (t instanceof Error e) throw e;
        return new IllegalStateException(t);
    }
}
