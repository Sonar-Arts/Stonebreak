package com.stonebreak.world.generation;

import com.openmason.engine.cenda.NativeLibraryLocator;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.GenerationAbi;
import com.stonebreak.abi.GenerationAbi.sbg_column;
import com.stonebreak.abi.GenerationAbi.sbg_curve;
import com.stonebreak.abi.Scratch;
import com.stonebreak.world.generation.abi.WorldgenAbi;
import com.stonebreak.world.generation.abi.WorldgenAbi.sbw_column_profile;
import com.stonebreak.world.generation.abi.WorldgenLibraries;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A generator of {@code libstonebreak_worldgen} ({@code sbg_generator}, {@code stonebreak/generation.h}), which makes a world's cubes on the
 * engine's own workers and answers for columns. libstonebreak has it behind a gate: once it is closing everybody is turned away with a
 * {@link TerrainClosedException}, and it goes when the last call is out of it.
 */
public final class NativeCubeGenerator implements AutoCloseable {

    /** Water level of a dry column. */
    public static final int NO_WATER = GenerationAbi.SBG_NO_WATER;
    /** Surface channel slots per column profile. */
    public static final int SURFACE_SLOTS = WorldgenAbi.SBW_SURFACE_SLOTS;

    /** What {@link #previewColumn} reports of a column's shape. */
    public static final int PREVIEW_CONTINENT = WorldgenAbi.SBW_PREVIEW_CONTINENT, PREVIEW_RANGES = WorldgenAbi.SBW_PREVIEW_RANGES,
        PREVIEW_RUGGEDNESS = WorldgenAbi.SBW_PREVIEW_RUGGEDNESS, PREVIEW_TEMPERATURE = WorldgenAbi.SBW_PREVIEW_TEMPERATURE,
        PREVIEW_MOISTURE = WorldgenAbi.SBW_PREVIEW_MOISTURE, PREVIEW_FIELDS = WorldgenAbi.SBW_PREVIEW_FIELDS;

    /** How many metres a block of a world stands for. */
    public enum TerrainScalePreset {
        /** 60 m blocks. */
        ONE_TO_FOUR,
        /** 30 m blocks, the terrain model's own pixels. */
        ONE_TO_TWO,
        /** 15 m blocks (experimental). */
        ONE_TO_ONE;

        private final Map<HeightCurveVersion, HeightCurveSpec> curves = new java.util.EnumMap<>(HeightCurveVersion.class);
        private final double horizontalMetresPerBlock;

        TerrainScalePreset() {
            try (Scratch s = Scratch.open()) {
                MemorySegment curve = s.bytes(sbg_curve.BYTES);
                for (HeightCurveVersion version : HeightCurveVersion.values()) {
                    GameLibrary.check(GenerationAbi.sbg_height_curve(ordinal(), version.number(), curve));
                    curves.put(version, HeightCurveSpec.of(version, curve));
                }
                horizontalMetresPerBlock = sbg_curve.get_metres(curve);
            }
        }

        public double horizontalMetresPerBlock() {
            return horizontalMetresPerBlock;
        }

        /** The first curve's rates (ocean, lowland, midland, highland). */
        public double[] curveRates() {
            return curves.get(HeightCurveVersion.V1).rates();
        }

        /** The first curve's knots (lowland top, highland base, half widths of the shore / midland / highland blends). */
        public double[] curveKnots() {
            return curves.get(HeightCurveVersion.V1).knots();
        }

        /** The height curve of a world of the terrain model with {@code version} (null = the current one). */
        public HeightCurveSpec heightCurve(HeightCurveVersion version) {
            return curves.get(HeightCurveVersion.orCurrent(version));
        }
    }

    /**
     * One height curve, metres to blocks.
     *
     * @param rates metres per block: ocean, lowland, midland, highland
     * @param knots metres: lowland top, highland base, shore / midland / highland blend half-widths
     * @param shelfMetresPerBlock the sea's shelf band, and after it the shallows; 0 for none
     */
    public record HeightCurveSpec(HeightCurveVersion version, double[] rates, double[] knots,
                                  double shelfMetresPerBlock, double shelfBaseM, double shelfBlendM,
                                  double shallowMetresPerBlock, double shallowBaseM, double shallowBlendM) {

        static HeightCurveSpec of(HeightCurveVersion version, MemorySegment c) {
            double[] rates = new double[4], knots = new double[5];
            MemorySegment.copy(c, ValueLayout.JAVA_DOUBLE, sbg_curve.rates, rates, 0, rates.length);
            MemorySegment.copy(c, ValueLayout.JAVA_DOUBLE, sbg_curve.knots, knots, 0, knots.length);
            return new HeightCurveSpec(version, rates, knots, sbg_curve.get_shelf_rate(c), sbg_curve.get_shelf_base(c), sbg_curve.get_shelf_blend(c),
                sbg_curve.get_shallow_rate(c), sbg_curve.get_shallow_base(c), sbg_curve.get_shallow_blend(c));
        }

        @Override
        public double[] rates() {
            return rates.clone();
        }

        @Override
        public double[] knots() {
            return knots.clone();
        }
    }

    /** One column's facts ({@code sbg_column}). */
    public record ColumnInfo(int height, int carvedHeight, int waterLevel, int biome, int surfaceBlock,
                             int poolDepth, int tree, int top, float temperature, float moisture) {
    }

    // ---- columns from Java ----------------------------------------------------------------------------------------------------------

    /**
     * Where the columns of a generator come from that makes no heights of its own, for column cube {@code (cx, cz)} (32 x 32
     * columns, arrays {@code [lz * 32 + lx]}). Called on native generator threads, concurrently; may
     * block; must not call back into this generator. Water {@link #NO_WATER} = dry; a river void is
     * {@code riverRoof > riverFloor}; {@code riverFlow} -1 = none; biome = BiomeType ordinal.
     */
    @FunctionalInterface
    public interface ColumnProfiles {
        boolean fill(long cx, long cz, int[] height, int[] water, int[] riverFloor, int[] riverRoof,
                     byte[] biome, byte[] riverFlow, short[] carve);

        /**
         * As {@link #fill(long, long, int[], int[], int[], int[], byte[], byte[], short[])} plus the surface channels:
         * {@code surface[slot * 1024 + lz * 32 + lx]}, pre-filled with 255 (no data).
         */
        default boolean fill(long cx, long cz, int[] height, int[] water, int[] riverFloor, int[] riverRoof,
                             byte[] biome, byte[] riverFlow, short[] carve, byte[] surface) {
            return fill(cx, cz, height, water, riverFloor, riverRoof, biome, riverFlow, carve);
        }

        /** How many tiles are worth keeping, and how many at most. */
        default void resize(int tiles, int most) {
        }

        /** Nobody asks any more: those that wait give up. */
        default void closeColumns() {
        }
    }

    /** What lends {@link ColumnProfiles} to the library: one set of functions for the process, which know them by a number. */
    static final class Columns {
        private static final Logger LOGGER = LoggerFactory.getLogger(ColumnProfiles.class);
        private static final Map<Long, ColumnProfiles> LENT = new ConcurrentHashMap<>();
        private static final AtomicLong NEXT = new AtomicLong();
        private static final MemorySegment FILL = GenerationAbi.sbg_profile_fn.pointer(Columns::fill, Arena.global());
        private static final MemorySegment RESIZE = GenerationAbi.sbg_profiles_resize.pointer(Columns::resize, Arena.global());
        private static final MemorySegment CLOSE = GenerationAbi.sbg_profiles_close.pointer(Columns::close, Arena.global());

        /** Into a {@code sbg_profiles}. They are let go when the library closes them. */
        static void lend(ColumnProfiles columns, MemorySegment to) {
            long number = NEXT.incrementAndGet();
            LENT.put(number, columns);
            GenerationAbi.sbg_profiles.set_user(to, MemorySegment.ofAddress(number));
            GenerationAbi.sbg_profiles.set_fill(to, FILL);
            GenerationAbi.sbg_profiles.set_resize(to, RESIZE);
            GenerationAbi.sbg_profiles.set_close(to, CLOSE);
        }

        static void forget(MemorySegment lent) {
            LENT.remove(GenerationAbi.sbg_profiles.get_user(lent).address());
        }

        /** One thread's buffers: fresh arrays for every column cube were a quarter of what a Daedalus session allocated. */
        private static final class Buffers {
            final int[] height = new int[1024], water = new int[1024], floor = new int[1024], roof = new int[1024];
            final byte[] biome = new byte[1024], flow = new byte[1024];
            final short[] carve = new short[1024];
            final byte[] surface = new byte[SURFACE_SLOTS * 1024];
            boolean inUse;

            Buffers clear() {
                for (int[] a : new int[][] {height, water, floor, roof}) Arrays.fill(a, 0);
                Arrays.fill(biome, (byte) 0);
                Arrays.fill(flow, (byte) 0);
                Arrays.fill(carve, (short) 0);
                Arrays.fill(surface, (byte) 0xFF);
                return this;
            }
        }

        private static final ThreadLocal<Buffers> BUFFERS = ThreadLocal.withInitial(Buffers::new);

        /** Nothing may be thrown into the native code. */
        private static int fill(MemorySegment user, long cx, long cz, MemorySegment out) {
            Buffers mine = BUFFERS.get();
            Buffers b = mine.inUse ? new Buffers().clear() : mine.clear();
            b.inUse = true;
            try {
                ColumnProfiles columns = LENT.get(user.address());
                if (columns == null || !columns.fill(cx, cz, b.height, b.water, b.floor, b.roof, b.biome, b.flow, b.carve, b.surface)) return 0;
                MemorySegment p = out.reinterpret(sbw_column_profile.BYTES);
                MemorySegment.copy(b.height, 0, p, ValueLayout.JAVA_INT, sbw_column_profile.height, 1024);
                MemorySegment.copy(b.water, 0, p, ValueLayout.JAVA_INT, sbw_column_profile.water, 1024);
                MemorySegment.copy(b.floor, 0, p, ValueLayout.JAVA_INT, sbw_column_profile.river_floor, 1024);
                MemorySegment.copy(b.roof, 0, p, ValueLayout.JAVA_INT, sbw_column_profile.river_roof, 1024);
                MemorySegment.copy(b.biome, 0, p, ValueLayout.JAVA_BYTE, sbw_column_profile.biome, 1024);
                MemorySegment.copy(b.flow, 0, p, ValueLayout.JAVA_BYTE, sbw_column_profile.river_flow, 1024);
                MemorySegment.copy(b.carve, 0, p, ValueLayout.JAVA_SHORT, sbw_column_profile.carve, 1024);
                MemorySegment.copy(b.surface, 0, p, ValueLayout.JAVA_BYTE, sbw_column_profile.surface, b.surface.length);
                return 1;
            } catch (Throwable t) {
                return 0; // whoever asked hears that there are no columns
            } finally {
                b.inUse = false;
            }
        }

        private static void resize(MemorySegment user, int tiles, int most) {
            ColumnProfiles columns = LENT.get(user.address());
            try {
                if (columns != null) columns.resize(tiles, most);
            } catch (Throwable t) {
                LOGGER.error("Column tiles could not be resized", t);
            }
        }

        private static void close(MemorySegment user) {
            ColumnProfiles columns = LENT.remove(user.address());
            try {
                if (columns != null) columns.closeColumns();
            } catch (Throwable t) {
                LOGGER.error("Columns could not be closed", t);
            }
        }
    }

    // ---- the library ----------------------------------------------------------------------------------------------------------------

    private static final String UNAVAILABLE_REASON = connect();

    /** Hands libstonebreak the generator's library by the address of one of its functions. What is wrong, or null. */
    private static String connect() {
        if (NativeLibraryLocator.locate(WorldgenLibraries.WORLDGEN) == null) return "libstonebreak_worldgen not found";
        if (!WorldgenAbi.API.available()) return WorldgenAbi.API.failure();
        return GenerationAbi.sbg_worldgen(WorldgenAbi.API.address("sbw_abi_version")) < 0 ? GameLibrary.error() : null;
    }

    /** True when the library is there and fits. */
    public static boolean isAvailable() {
        return UNAVAILABLE_REASON == null;
    }

    /** Why {@link #isAvailable()} is false (null when it is true). */
    public static String unavailableReason() {
        return UNAVAILABLE_REASON;
    }

    // ---- a generator ----------------------------------------------------------------------------------------------------------------

    /** {@code sbg_generator*}; it goes with the terrain it belongs to, or with this object. */
    private final MemorySegment generator;

    NativeCubeGenerator(MemorySegment generator) {
        this.generator = generator;
    }

    /** One of its own from a {@code sbw_gen_config}; {@code columns} for one of somebody else's columns. */
    static NativeCubeGenerator create(MemorySegment config, ColumnProfiles columns) {
        if (!isAvailable()) throw new IllegalStateException("native cube generator unavailable: " + UNAVAILABLE_REASON);
        try (Arena a = Arena.ofConfined()) {
            MemorySegment lent = MemorySegment.NULL;
            if (columns != null) {
                lent = GenerationAbi.sbg_profiles.allocate(a);
                Columns.lend(columns, lent);
            }
            MemorySegment made = GenerationAbi.sbg_generator_create(config, lent);
            if (made.equals(MemorySegment.NULL)) {
                if (columns != null) Columns.forget(lent);
                throw new IllegalArgumentException(GameLibrary.error());
            }
            return new NativeCubeGenerator(made.reinterpret(Arena.ofAuto(), GenerationAbi::sbg_generator_destroy));
        }
    }

    /** {@code result}, or what it says went wrong. */
    static int check(int result) {
        if (result == GenerationAbi.SBG_CLOSED) throw new TerrainClosedException(GameLibrary.error());
        return GameLibrary.check(result);
    }

    /** The {@code const cv_generator*} for the engine's stream, which must end before {@link #close()}. */
    public MemorySegment generator() {
        MemorySegment table = GenerationAbi.sbg_generator_table(generator);
        if (table.equals(MemorySegment.NULL)) throw new TerrainClosedException(GameLibrary.error());
        return table;
    }

    /** Never-generated surface of column cube (cx, cz): sky[1024], top[1024]; false when unknown. */
    public boolean columnSurface(long cx, long cz, long[] sky, long[] top) {
        try (Scratch a = Scratch.open()) {
            MemorySegment s = a.bytes(8 * 1024), t = a.bytes(8 * 1024);
            if (check(GenerationAbi.sbg_generator_surface(generator, cx, cz, s, t)) == 0) return false;
            MemorySegment.copy(s, ValueLayout.JAVA_LONG, 0, sky, 0, 1024);
            MemorySegment.copy(t, ValueLayout.JAVA_LONG, 0, top, 0, 1024);
            return true;
        }
    }

    /** One of the two that sample columns: this generator, or a terrain that picks one by the distance between them. */
    @FunctionalInterface
    interface Sampler {
        int run(MemorySegment heights, MemorySegment water, MemorySegment surface, MemorySegment trees);
    }

    /** Runs {@code sampler} over {@code n} columns. All but the heights may be null. */
    static void sample(int n, int[] heights, int[] water, short[] surface, int[] trees, Sampler sampler) {
        try (Scratch a = Scratch.open()) {
            MemorySegment h = a.bytes(4L * n);
            MemorySegment w = water == null ? MemorySegment.NULL : a.bytes(4L * n);
            MemorySegment s = surface == null ? MemorySegment.NULL : a.bytes(2L * n);
            MemorySegment t = trees == null ? MemorySegment.NULL : a.bytes(4L * n);
            check(sampler.run(h, w, s, t));
            MemorySegment.copy(h, ValueLayout.JAVA_INT, 0, heights, 0, n);
            if (water != null) MemorySegment.copy(w, ValueLayout.JAVA_INT, 0, water, 0, n);
            if (surface != null) MemorySegment.copy(s, ValueLayout.JAVA_SHORT, 0, surface, 0, n);
            if (trees != null) MemorySegment.copy(t, ValueLayout.JAVA_INT, 0, trees, 0, n);
        }
    }

    /**
     * Columns over a count x count grid at (x0 + ix*stride, z0 + iz*stride), indexed [ix*count + iz]. Outputs other than heights
     * may be null; trees are 0 or (kind + 1) | trunkHeight &lt;&lt; 8; surfaces are block ids.
     */
    public void sampleColumns(long x0, long z0, int count, int stride, boolean carved, int[] outHeights,
                              int[] outWater, short[] outSurface, int[] outTrees) {
        sample(count * count, outHeights, outWater, outSurface, outTrees,
            (h, w, s, t) -> GenerationAbi.sbg_generator_sample(generator, x0, z0, count, stride, carved ? 1 : 0, h, w, s, t));
    }

    /**
     * Blocks from the nearest viewer to what the far terrain's call running on this thread asks for, or -1 when none is.
     */
    public static int lodDistance() {
        return GenerationAbi.sbg_far_distance();
    }

    /**
     * The far terrain asks {@code coarse} for cells of at least {@code minCell} blocks instead of this generator; at most two
     * such, before it asks. {@code coarse} must be closed after everything that reads the far terrain.
     */
    public void lodCoarse(int minCell, NativeCubeGenerator coarse) {
        check(GenerationAbi.sbg_generator_lod_coarse(generator, minCell, coarse.generator));
    }

    /**
     * Terrain-mapper preview of one Standard column without building its tile: {@code outInts[4]} = surface height,
     * water level ({@link #NO_WATER} dry), biome ({@code BiomeType} ordinal), river flow octant (0..7, -1 none);
     * {@code outFields[PREVIEW_FIELDS]} = the shape's fields ({@code PREVIEW_*}). {@code hydro}: the world's own
     * column (rivers and lakes; an 8,192-block region is built on first touch); otherwise the pointwise shape with the
     * world's sea and lakes (no rivers; far zoom). Either output may be null.
     */
    public void previewColumn(long x, long z, boolean hydro, int[] outInts, float[] outFields) {
        try (Scratch a = Scratch.open()) {
            MemorySegment i = outInts == null ? MemorySegment.NULL : a.bytes(4 * 4);
            MemorySegment f = outFields == null ? MemorySegment.NULL : a.bytes(4 * PREVIEW_FIELDS);
            check(GenerationAbi.sbg_generator_preview(generator, x, z, hydro ? 1 : 0, i, f));
            if (outInts != null) MemorySegment.copy(i, ValueLayout.JAVA_INT, 0, outInts, 0, 4);
            if (outFields != null) MemorySegment.copy(f, ValueLayout.JAVA_FLOAT, 0, outFields, 0, PREVIEW_FIELDS);
        }
    }

    public ColumnInfo queryColumn(long x, long z) {
        try (Scratch a = Scratch.open()) {
            MemorySegment c = a.bytes(sbg_column.BYTES);
            check(GenerationAbi.sbg_generator_column(generator, x, z, c));
            return new ColumnInfo(sbg_column.get_height(c), sbg_column.get_carved_height(c), sbg_column.get_water(c), sbg_column.get_biome(c),
                sbg_column.get_surface(c), sbg_column.get_pool_depth(c), sbg_column.get_tree(c), sbg_column.get_top(c),
                sbg_column.get_temperature(c), sbg_column.get_moisture(c));
        }
    }

    /** True once it is closing: every new call is refused. */
    public boolean isClosing() {
        return GenerationAbi.sbg_generator_closing(generator) != 0;
    }

    /** Calls in flight right now (tests, diagnostics). */
    int callsInFlight() {
        return GenerationAbi.sbg_generator_inside(generator);
    }

    /** Refuses new calls, waits for those in flight and lets the generator go; one that does not return in 30 s keeps it. */
    @Override
    public void close() {
        GenerationAbi.sbg_generator_close(generator);
    }
}
