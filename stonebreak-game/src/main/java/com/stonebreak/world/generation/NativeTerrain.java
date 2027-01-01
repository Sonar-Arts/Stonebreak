package com.stonebreak.world.generation;

import com.openmason.engine.voxel.world.CubeLod;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.GenerationAbi;
import com.stonebreak.abi.GenerationAbi.sbg_far;
import com.stonebreak.abi.GenerationAbi.sbg_terrain_desc;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.abi.TerrainModelAbi.sbg_daedalus_world;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.world.fastlod.FastLodQuality;
import com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset;
import com.stonebreak.world.generation.biomes.BiomeType;
import com.stonebreak.world.generation.diffusion.DiffusionTileCache;
import com.stonebreak.world.generation.diffusion.FarLandCalls;
import com.stonebreak.world.generation.diffusion.tgmpipe.TGMPipe;
import com.stonebreak.world.generation.features.VegetationGenerator;
import com.stonebreak.world.operations.WorldConfiguration;
import com.stonebreak.world.voxel.BlockStateRegistry;
import org.slf4j.LoggerFactory;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.function.IntFunction;

/**
 * A world's land: {@code sbg_terrain} ({@code stonebreak/generation.h}), which sets up {@code libstonebreak_worldgen} as the world's choices want it
 * and answers for columns without loading a cube.
 *
 * <p>{@link TerrainGeneratorType#STANDARD} makes its heights from noise. The heights, water, rivers and biomes of
 * {@link TerrainGeneratorType#DIFFUSION} worlds come from DaedalusTGM-Exp's tiles ({@code sbg_daedalus_columns}, {@code stonebreak/terrain_model.h});
 * everything else, caves and plants, is the generator's as well.
 */
public final class NativeTerrain implements TerrainGenerator, AutoCloseable {

    /** The relief waits for this long without a more urgent tile request ({@link TGMPipe#awaitQuiet}) ... */
    private static final long RELIEF_QUIET_MS = Long.getLong("stonebreak.tgmpipe.reliefQuietMs", 1500L);
    /** ... but never longer than this per relief tile (clouds over a long flight still learn the terrain). */
    private static final long RELIEF_MAX_WAIT_MS = Long.getLong("stonebreak.tgmpipe.reliefMaxWaitMs", 20_000L);

    private final TerrainGeneratorType type;
    private final TerrainScalePreset scale;
    private final ClimateLayout climateLayout;
    private final HeightCurveVersion heightCurve;
    private final StandardShapeVersion standardShape;
    /** The far terrain's calls into the generators, which may wait for tiles. */
    private final FarLandCalls farLandCalls;
    /** {@code sbg_terrain*}; it goes with this object. */
    private final MemorySegment terrain;
    private final NativeCubeGenerator generator;

    private NativeTerrain(long seed, TerrainGeneratorType type, TerrainScalePreset scale, ClimateLayout layout, HeightCurveVersion curve,
                          WorldFeatureVersion features, StandardShapeVersion shape, BlockStateRegistry states,
                          IntFunction<NativeCubeGenerator.ColumnProfiles> columns) {
        if (!isAvailable()) throw new IllegalStateException("native cube generator unavailable: " + NativeCubeGenerator.unavailableReason());
        this.type = type;
        this.scale = scale;
        this.climateLayout = layout;
        this.heightCurve = curve;
        this.standardShape = shape;
        this.farLandCalls = new FarLandCalls();
        Arena mine = Arena.ofAuto();
        try (Arena a = Arena.ofConfined()) {
            MemorySegment world = describe(a, seed, type, scale, layout, curve, features, shape, states);
            if (columns != null) {
                sbg_terrain_desc.set_columns(world, GenerationAbi.sbg_terrain_desc_columns.pointer((user, lod, out) -> open(columns, lod, out), mine));
            } else if (type == TerrainGeneratorType.DIFFUSION) {
                MemorySegment tiles = sbg_daedalus_world.allocate(mine);
                sbg_daedalus_world.set_model(tiles, TGMPipe.getInstance().model());
                sbg_daedalus_world.set_far(tiles, farLandCalls.handle());
                sbg_daedalus_world.set_seed(tiles, seed);
                sbg_daedalus_world.set_scale(tiles, scale.ordinal());
                sbg_daedalus_world.set_layout(tiles, layout.ordinal());
                sbg_daedalus_world.set_curve(tiles, curve.number());
                sbg_daedalus_world.set_shade(tiles, features.shade() && off("stonebreak.shade", 1) == 0 ? 1 : 0);
                sbg_terrain_desc.set_user(world, tiles);
                sbg_terrain_desc.set_columns(world, TerrainModelAbi.API.address("sbg_daedalus_columns"));
            }
            MemorySegment made = GenerationAbi.sbg_terrain_create(GameContent.handle(), world);
            if (made.equals(MemorySegment.NULL)) throw new IllegalStateException(GameLibrary.error());
            terrain = made.reinterpret(mine, GenerationAbi::sbg_terrain_destroy);
            generator = new NativeCubeGenerator(GenerationAbi.sbg_terrain_generator(terrain).reinterpret(mine, null));
        }
    }

    /** A {@code sbg_terrain_desc}, without columns. */
    static MemorySegment describe(Arena a, long seed, TerrainGeneratorType type, TerrainScalePreset scale, ClimateLayout layout,
                                  HeightCurveVersion curve, WorldFeatureVersion features, StandardShapeVersion shape, BlockStateRegistry states) {
        MemorySegment world = sbg_terrain_desc.allocate(a);
        sbg_terrain_desc.set_seed(world, seed);
        sbg_terrain_desc.set_type(world, type.ordinal());
        sbg_terrain_desc.set_scale(world, scale.ordinal());
        sbg_terrain_desc.set_layout(world, layout.ordinal());
        sbg_terrain_desc.set_curve(world, curve.number());
        sbg_terrain_desc.set_features(world, features.number());
        sbg_terrain_desc.set_shape(world, shape.number());
        sbg_terrain_desc.set_without(world, without());
        if (states != null) sbg_terrain_desc.set_states(world, states.handle());
        return world;
    }

    /** What is switched off for a comparison: {@code -Dstonebreak.shade=off} and the like. Never kept with a world. */
    private static int without() {
        return off("stonebreak.shade", GenerationAbi.SBG_WITHOUT_SHADE) | off("stonebreak.boulders", GenerationAbi.SBG_WITHOUT_BOULDERS)
            | off("stonebreak.landSurface", GenerationAbi.SBG_WITHOUT_LAND_SURFACE) | off("stonebreak.vegetation", GenerationAbi.SBG_WITHOUT_VEGETATION)
            | off("stonebreak.tgmpipe.coarseLod", GenerationAbi.SBG_WITHOUT_COARSE)
            | (Integer.getInteger("stonebreak.tgmpipe.maxCachedTiles") != null ? GenerationAbi.SBG_WITHOUT_TILE_BUDGET : 0);
    }

    private static int off(String property, int what) {
        return "off".equalsIgnoreCase(System.getProperty(property)) ? what : 0;
    }

    /** The library asks for made-up columns, exact ones (lod 1) or coarse. Nothing may be thrown into it. */
    private static int open(IntFunction<NativeCubeGenerator.ColumnProfiles> columns, int lod, MemorySegment out) {
        try {
            NativeCubeGenerator.Columns.lend(columns.apply(lod), out.reinterpret(GenerationAbi.sbg_profiles.BYTES));
            return 1;
        } catch (Throwable t) {
            LoggerFactory.getLogger(NativeTerrain.class).error("No columns of lod {}", lod, t);
            return 0;
        }
    }

    /**
     * Builds the generator for a world. {@code states} is the world's table of state names, which the generator writes some of.
     *
     * @throws IllegalStateException when {@code libstonebreak_worldgen} is missing or does not fit
     */
    public static NativeTerrain create(long seed, TerrainGeneratorType type, TerrainScalePreset scale,
                                       BlockStateRegistry states) {
        return create(seed, type, scale, null, null, null, null, states);
    }

    /**
     * The same for a world with choices of its own, which are fixed when a world is made and saved with it; null is what a new world gets.
     * {@code layout} and {@code curve} are of {@code DIFFUSION} worlds, {@code standard} of Standard ones, and of {@code features} those have the
     * Shade alone.
     */
    public static NativeTerrain create(long seed, TerrainGeneratorType type, TerrainScalePreset scale,
                                       ClimateLayout layout, HeightCurveVersion curve, WorldFeatureVersion features,
                                       StandardShapeVersion standard, BlockStateRegistry states) {
        WorldFeatureVersion f = WorldFeatureVersion.orCurrent(features);
        TerrainGeneratorType t = type == null ? TerrainGeneratorType.STANDARD : type;
        TerrainScalePreset s = scale == null ? TerrainScalePreset.ONE_TO_FOUR : scale;
        ClimateLayout l = ClimateLayout.orDefault(layout);
        HeightCurveVersion c = HeightCurveVersion.orCurrent(curve);
        if (t == TerrainGeneratorType.DIFFUSION) TGMPipe.getInstance().ensureRunning();
        return new NativeTerrain(seed, t, s, l, c, f, StandardShapeVersion.orCurrent(standard), states, null);
    }

    /** A world of the terrain model over other columns, for tests. */
    static NativeTerrain over(long seed, TerrainScalePreset scale, WorldFeatureVersion features, IntFunction<NativeCubeGenerator.ColumnProfiles> columns) {
        return new NativeTerrain(seed, TerrainGeneratorType.DIFFUSION, scale, ClimateLayout.DEFAULT, HeightCurveVersion.CURRENT,
            features, StandardShapeVersion.CURRENT, null, columns);
    }

    /** True when the native generator library is loadable (else {@link NativeCubeGenerator#unavailableReason}). */
    public static boolean isAvailable() {
        return NativeCubeGenerator.isAvailable();
    }

    public NativeCubeGenerator nativeGenerator() {
        return generator;
    }

    /** This terrain as the far terrain's {@link CubeLod.Source}: one user at a time, closed before its {@link CubeLod}. */
    public FarLand openFarLand() {
        NativeCubeGenerator.check(GenerationAbi.sbg_terrain_far_open(terrain));
        farLandCalls.open();
        return new FarLand();
    }

    /** What the far terrain needs of this terrain. */
    public final class FarLand implements AutoCloseable {

        /**
         * @param quality how far caves and trees reach
         * @param threads calls into the generator at a time
         */
        public CubeLod.Source source(FastLodQuality quality, int threads) {
            try (Scratch s = Scratch.open()) {
                MemorySegment far = s.bytes(sbg_far.BYTES);
                GameLibrary.check(GenerationAbi.sbg_terrain_far(terrain, quality.ordinal(), s.of(lodCacheTag()), far));
                return new CubeLod.Source(cvGenerator(), sbg_far.get_version(far), sbg_far.get_carve_level(far), sbg_far.get_tree_level(far), threads,
                    sbg_far.get_keep(far) != 0);
            }
        }

        /** Fails the calls that wait for a tile, so that the LOD can end; the terrain itself goes on. */
        @Override
        public void close() {
            farLandCalls.close();
        }
    }

    /** The {@code const cv_generator*} for the world's stream. */
    public MemorySegment cvGenerator() {
        return generator.generator();
    }

    /** The world's Standard shape (used by STANDARD worlds only). */
    public StandardShapeVersion standardShape() {
        return standardShape;
    }

    /** Names this land for what is kept of it. */
    @Override
    public String lodCacheTag() {
        String tag;
        try (Scratch s = Scratch.open()) {
            tag = s.text((out, cap) -> GenerationAbi.sbg_terrain_tag(terrain, out, cap));
        }
        if (type != TerrainGeneratorType.DIFFUSION) return tag;
        String ns = TGMPipe.getInstance().cacheNamespace(scale, climateLayout, heightCurve);
        return tag + ":" + TGMPipe.MODEL_NAME + ":" + (ns != null ? ns : "offline");
    }

    /**
     * Ends the land (no stream may still use it). Queries still running on other threads finish first and later ones are refused with
     * {@link TerrainClosedException}; those that wait for a tile give up.
     */
    @Override
    public void close() {
        GenerationAbi.sbg_terrain_close(terrain);
    }

    /** As many tiles are kept as the far terrain from {@code innerBlocks} to {@code outerBlocks} needs. */
    @Override
    public void lodRing(int innerBlocks, int outerBlocks, int blocksPerCell) {
        NativeCubeGenerator.check(GenerationAbi.sbg_terrain_ring(terrain, innerBlocks, outerBlocks, blocksPerCell));
    }

    /** The weather's relief, from the coarsest tiles and after every tile of the far terrain ({@link TGMPipe#PRIORITY_RELIEF}). */
    @Override
    public void sampleReliefHeights(int worldX0, int worldZ0, int count, int stride, int[] outHeights) {
        if (type != TerrainGeneratorType.DIFFUSION) {
            relief(worldX0, worldZ0, count, stride, outHeights);
            return;
        }
        // Background work: only once the chunks and the far terrain have stopped asking for tiles for a moment (at most 20 s).
        TGMPipe.awaitQuiet(RELIEF_QUIET_MS, RELIEF_MAX_WAIT_MS);
        DiffusionTileCache.deferred(TGMPipe.PRIORITY_RELIEF, () -> {
            relief(worldX0, worldZ0, count, stride, outHeights);
            return null;
        });
    }

    private void relief(int x0, int z0, int count, int stride, int[] heights) {
        sample(count * count, heights, null, null, null, (h, w, s, t) -> GenerationAbi.sbg_terrain_relief(terrain, x0, z0, count, stride, h));
    }

    /** From the same tiles as {@link #sampleReliefHeights}, and as patiently. */
    @Override
    public void sampleReliefBiomes(int worldX0, int worldZ0, int count, int stride, BiomeType[] outBiomes) {
        if (type != TerrainGeneratorType.DIFFUSION) {
            reliefBiomes(worldX0, worldZ0, count, stride, outBiomes);
            return;
        }
        TGMPipe.awaitQuiet(RELIEF_QUIET_MS, RELIEF_MAX_WAIT_MS);
        DiffusionTileCache.deferred(TGMPipe.PRIORITY_RELIEF, () -> {
            reliefBiomes(worldX0, worldZ0, count, stride, outBiomes);
            return null;
        });
    }

    private void reliefBiomes(int x0, int z0, int count, int stride, BiomeType[] out) {
        try (Scratch s = Scratch.open()) {
            MemorySegment all = s.bytes(4L * count * count);
            NativeCubeGenerator.check(GenerationAbi.sbg_terrain_biomes(terrain, x0, z0, count, stride, all));
            for (int i = 0; i < count * count; i++) out[i] = biome(all.getAtIndex(ValueLayout.JAVA_INT, i));
        } catch (RuntimeException e) {
            throw failure(e);
        }
    }

    /** True once {@link #close()} began (every query is refused from then on). */
    public boolean isClosing() {
        return generator.isClosing();
    }

    /**
     * A failed query as the exception to throw: {@link TerrainClosedException} when the terrain is shutting down - it is closing, or this
     * DIFFUSION world's tile service was stopped on purpose (quit) so that there was nothing to answer with - else {@code e} unchanged.
     */
    private RuntimeException failure(RuntimeException e) {
        if (e instanceof TerrainClosedException) {
            return e;
        }
        if (generator.isClosing()) {
            return new TerrainClosedException("terrain closed: " + e.getMessage(), e);
        }
        if (type == TerrainGeneratorType.DIFFUSION && TGMPipe.getInstance().isShutDown()) {
            return new TerrainClosedException("terrain service stopped: " + e.getMessage(), e);
        }
        return e;
    }

    // ---- column queries -----------------------------------------------------------------------------------

    public NativeCubeGenerator.ColumnInfo queryColumn(long x, long z) {
        try {
            return generator.queryColumn(x, z);
        } catch (RuntimeException e) {
            throw failure(e);
        }
    }

    @Override
    public BiomeType getBiomeAt(int x, int z) {
        return biome(queryColumn(x, z).biome());
    }

    private static BiomeType biome(int b) {
        return b >= 0 && b < BIOMES.length ? BIOMES[b] : BiomeType.PLAINS;
    }

    private static final BiomeType[] BIOMES = BiomeType.values();

    @Override
    public int getShapedHeightAt(int x, int z) {
        return queryColumn(x, z).height();
    }

    @Override
    public int getFinalTerrainHeightAt(int x, int z) {
        return queryColumn(x, z).height();
    }

    @Override
    public int getWaterLevelAt(int x, int z) {
        return queryColumn(x, z).waterLevel();
    }

    @Override
    public void sampleColumns(int worldX0, int worldZ0, int count, int stride, int[] outHeights,
                              int[] outWaterLevels, BlockType[] outSurface,
                              VegetationGenerator.TreeSample[] outTrees) {
        columns(worldX0, worldZ0, count, stride, true, outHeights, outWaterLevels, outSurface, outTrees);
    }

    @Override
    public void sampleRawColumns(int worldX0, int worldZ0, int count, int stride, int[] outHeights,
                                 int[] outWaterLevels, BlockType[] outSurface) {
        columns(worldX0, worldZ0, count, stride, false, outHeights, outWaterLevels, outSurface, null);
    }

    private void columns(int x0, int z0, int count, int stride, boolean carved, int[] outHeights, int[] outWater, BlockType[] outSurface,
                         VegetationGenerator.TreeSample[] outTrees) {
        int n = count * count;
        short[] surface = outSurface != null ? new short[n] : null;
        int[] trees = outTrees != null ? new int[n] : null;
        sample(n, outHeights, outWater, surface, trees,
            (h, w, s, t) -> GenerationAbi.sbg_terrain_sample(terrain, x0, z0, count, stride, carved ? 1 : 0, h, w, s, t));
        for (int i = 0; i < n; i++) {
            if (outSurface != null) {
                BlockType bt = BlockType.getById(Short.toUnsignedInt(surface[i]));
                outSurface[i] = bt != null ? bt : BlockType.STONE;
            }
            if (outTrees != null) outTrees[i] = treeSample(trees[i]);
        }
    }

    private void sample(int n, int[] heights, int[] water, short[] surface, int[] trees, NativeCubeGenerator.Sampler sampler) {
        try {
            NativeCubeGenerator.sample(n, heights, water, surface, trees, sampler);
        } catch (RuntimeException e) {
            throw failure(e);
        }
    }

    private static final VegetationGenerator.TreeKind[] TREES = VegetationGenerator.TreeKind.values();

    /** A tree of {@code sbg_terrain_sample}, or null. */
    static VegetationGenerator.TreeSample treeSample(int code) {
        int kind = (code & 0xFF) - 1;
        return kind < 0 || kind >= TREES.length ? null : new VegetationGenerator.TreeSample(TREES[kind], (code >>> 8) & 0xFF);
    }
}
