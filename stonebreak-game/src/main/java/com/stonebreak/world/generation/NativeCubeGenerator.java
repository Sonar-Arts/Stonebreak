package com.stonebreak.world.generation;

import com.openmason.engine.cenda.NativeLibraryLocator;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.world.generation.abi.WorldgenAbi;
import com.stonebreak.world.generation.abi.WorldgenAbi.sbw_column_info;
import com.stonebreak.world.generation.abi.WorldgenAbi.sbw_column_profile;
import com.stonebreak.world.generation.abi.WorldgenAbi.sbw_gen_config;
import com.stonebreak.world.generation.abi.WorldgenLibraries;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.Path;
import java.util.List;
import java.util.function.ToIntFunction;

/**
 * The native cube generator ({@code libstonebreak_worldgen}, #446): the whole Stonebreak world generator behind Open
 * Mason's {@code cv_generator}. Calls and layouts are generated ({@link WorldgenAbi}) from
 * {@code stonebreak-game/native/include/stonebreak/worldgen.h}, which documents them.
 *
 * <p>{@link #generator()} is the {@code const cv_generator*} the engine's voxel streamer takes
 * ({@code cv_stream_desc.generator}); the engine calls it on its own workers, nothing crosses back into
 * Java except the column-profile upcall of {@link Kind#PROFILE} worlds (diffusion / TGM terrain). The
 * column sampler mirrors {@code TerrainGenerator.sampleColumns / sampleRawColumns}.
 *
 * <p>Not wired into the game yet (#447 adopts it). Block ids come from the runtime registry
 * ({@link #registryBlockIds()}), never from constants.
 */
public final class NativeCubeGenerator implements AutoCloseable {

    /** Water level of a dry column. */
    public static final int NO_WATER = WorldgenAbi.SBW_NO_WATER;
    public static final int FLAG_PEAK_DAMP = WorldgenAbi.SBW_FLAG_PEAK_DAMP, FLAG_DEEP_LAYERS = WorldgenAbi.SBW_FLAG_DEEP_LAYERS,
        FLAG_FEATURES = WorldgenAbi.SBW_FLAG_FEATURES;
    /**
     * The Shade (SBW ABI 7, Project-Heracles): Standard's selector picks it for dry temperate land; Shade columns
     * (also profile-kind ones the column source marks Shade) lay dry grass and grow dry oaks. Set per world by
     * {@link WorldFeatureVersion#shade()} (V5+), so saved worlds never grow Shade beside their explored terrain.
     */
    public static final int FLAG_SHADE = WorldgenAbi.SBW_FLAG_SHADE;
    /** PROFILE kind: ravines and sinkholes follow the profiles' carve codes (SBW ABI 4), not the hash. */
    public static final int FLAG_PROFILE_CARVE = WorldgenAbi.SBW_FLAG_PROFILE_CARVE;
    /**
     * PROFILE kind: the ocean floor's surface block follows depth, slope and shelter (sand shallows, gravel on swept or
     * steep floors, clay in deep or sheltered water, rock on cliffed coasts) instead of ~97 % sand (2026-11-19; set for
     * height-curve v2 DaedalusTGM-Exp worlds, so saved v1 worlds keep their sea bed).
     */
    public static final int FLAG_SEA_FLOOR = WorldgenAbi.SBW_FLAG_SEA_FLOOR;
    /**
     * PROFILE kind: population places boulders - pebbles to glacial erratics, boulder fields, scree aprons - with shapes
     * from the procedural source and the rock bank {@link Config#rockBank} (2026-11-19; set per world by
     * {@link WorldFeatureVersion}, so saved worlds never grow boulders beside terrain generated without them).
     */
    public static final int FLAG_BOULDERS = WorldgenAbi.SBW_FLAG_BOULDERS;
    /**
     * PROFILE kind: dry land's surface block follows the terrain model's surface-detail channels (rock exposure, scree,
     * roughness; 1 m lidar-trained, agent L 2026-11-19): bare rock, talus gravel / cobble, broken ground. A no-op where
     * a tile carries no such channel (models without {@code surface.pt}); set per world by {@link WorldFeatureVersion}
     * (V2+), so saved worlds never change surface materials at their explored edge.
     */
    public static final int FLAG_LAND_SURFACE = WorldgenAbi.SBW_FLAG_LAND_SURFACE;
    /**
     * PROFILE kind: trees (density, size, clearings) and ground vegetation (bushes, grass, flowers, bare and wet-meadow
     * patches) follow the terrain model's vegetation channels (SBW ABI 5 surface slots 0..7; agent V 2026-11-19). A
     * no-op where a tile carries no such channel (models without {@code veg.pt}); set per world by
     * {@link WorldFeatureVersion} (V3+), so saved worlds never change vegetation at their explored edge.
     */
    public static final int FLAG_VEGETATION = WorldgenAbi.SBW_FLAG_VEGETATION;
    /**
     * With {@link #FLAG_VEGETATION}: open the land up - big meadow patches by biome on wooded land, a steeper cover-to-density curve - so
     * temperate land is not ~90 % closed forest (2026-11-20); set per world by {@link WorldFeatureVersion} (V4+).
     */
    public static final int FLAG_VEG_OPEN_LAND = WorldgenAbi.SBW_FLAG_VEG_OPEN_LAND;
    public static final int SAMPLE_CARVED = WorldgenAbi.SBW_SAMPLE_CARVED;
    /** Surface channel slots per column profile ({@code SBW_SURFACE_SLOTS}). */
    public static final int SURFACE_SLOTS = WorldgenAbi.SBW_SURFACE_SLOTS;

    /** Generator kinds (worldgen.h SBW_KIND_*). */
    public enum Kind { STANDARD, PROFILE }

    /** Block roles in {@code sbw_block} order; names are the {@link BlockType} names they map to. */
    public enum Block {
        AIR, WATER, STONE, BEDROCK, MAGMA, DIRT, GRASS, SAND, RED_SAND, SANDSTONE, RED_SANDSTONE,
        GRAVEL, CLAY, SNOWY_DIRT, SWAMPY_GRASS, ICE, SNOW, COAL_ORE, IRON_ORE, CRYSTAL, LIMESTONE,
        LIMESTONE_STALAGMITE, WOOD, LEAVES, ELM_WOOD_LOG, ELM_LEAVES, PINE, PINE_LEAVES, CYPRESS_LOG,
        CYPRESS_LEAVES, ROSE, WILDGRASS, DANDELION, CACTUS,
        /* native SBW_RED_SAND_COBBLESTONE: Project-Heracles renamed the block */
        COBBLED_RED_SANDSTONE,
        /* 2026-11-19, boulders; native SBW_SAND_COBBLESTONE = Heracles' COBBLED_SANDSTONE */
        COBBLESTONE, COBBLED_SANDSTONE,
        /* SBW ABI 6 (Project-Heracles): wild bushes on plains grass */
        BLUEBERRY_BUSH,
        /* SBW ABI 7 (Project-Heracles): The Shade's ground and trees */
        DRY_GRASS, DRY_OAK_LOG, DRY_OAK_LEAVES,
        /* added within SBW ABI 7 (2026-11-22): sparse dead bushes on desert sand; an older library ignores it */
        DEAD_BUSH,
        /* added within SBW ABI 7 (2026-12-26): seaweed on sea, lake and river floors; an older library ignores it */
        SEAWEED,
        /* added within SBW ABI 7 (2026-12-26): kelp forests on sea and lake floors; an older library ignores it */
        KELP
    }

    /**
     * Terrain scale of a world: metres per block horizontally and the height curve's metres per block.
     * The distilled shape was fitted at 1:4; 1:2 is that shape at twice the size (a refit is optional).
     *
     * <p>Two views of the height curve: {@link #curveRates()} / {@link #curveKnots()} are the v1 curve the native
     * Standard generator uses (never changes: Standard worlds keep their terrain), and {@link #heightCurve} is the
     * full curve of a DaedalusTGM-Exp world of a given {@link HeightCurveVersion}, as TGMPipe reads it. A preset gives
     * its v1 rates (+ optional own knots) and its v2 sea ({@link SeaBandsV2}); a new preset adds a constant here and the
     * mirror in {@code world_config.CURVE_V2}.
     */
    public enum TerrainScalePreset {
        /**
         * 60 m blocks (today's world). v2 sea (round 2, sweep vs 16 real coasts): shallows 4 m per block to ~-24 m,
         * shelf 6 to ~-300 m, deep ocean 32 (v1: 48): coastal seas 5 / 12 / 20 / 38 blocks deep at 0-0.5 / 0.5-2 / 2-5 /
         * 5-15 km, 6.7 % of the coastal sea under 3 blocks, 38 % block-flat (v1: 62 %); trench -9.7 km at y -275.
         */
        ONE_TO_FOUR(60.0, new double[]{48.0, 16.0, 24.0, 38.0}, SeaBandsV2.scaled(1.0, 32.0)),
        /**
         * 30 m blocks (the terrain model's native pixels); rates halved, same exaggeration. v2 sea: half of 1:4's
         * shallows and shelf rates; deep ocean 32 so the deepest trench (-9.7 km) lands at y -312 (24 would put it on
         * the -384 floor; 40 left the far sea block-flat).
         */
        ONE_TO_TWO(30.0, new double[]{24.0, 8.0, 12.0, 19.0}, SeaBandsV2.scaled(0.5, 32.0)),
        /**
         * 15 m blocks (EXPERIMENTAL, 2026-11-19): DaedalusTGM-Exp draws them with its SR-15 node (30 m pixels -&gt; 15 m).
         * Height curve = the user's CAP decision (2026-11-18), not less exaggeration: 1:4's exaggeration (a quarter of
         * its rates: lowland 4, midland ramp to ~6) holds up to ~2 km; above it the rate climbs smoothly (highland
         * blend +-1 km around 2.6 km) to 32 m per block, so the model's soft-capped summits (&lt; 5150 m) end at
         * y ~631 under the build limit (3 km: y ~563, 4 km: y ~595). v2 sea: a quarter of 1:4's shallows and shelf
         * rates (1 / 1.5 m per block), deep ocean 48, so the deepest trench (-9.7 km) lands at y -277 (Challenger
         * -10.9 km at -302). Standard worlds use the v1 rates (ocean 12) with the same knots.
         */
        ONE_TO_ONE(15.0, new double[]{12.0, 4.0, 6.85, 32.0}, SeaBandsV2.scaled(0.25, 48.0),
                new double[]{600.0, 2600.0, 60.0, 150.0, 1000.0});

        private static final double[] KNOTS = {600.0, 2000.0, 60.0, 150.0, 300.0};
        private final double horizontalMetresPerBlock;
        private final double[] curveRates;
        private final SeaBandsV2 seaV2;
        /** The preset's own knots, or null for the shared {@link #KNOTS}. */
        private final double[] knots;

        TerrainScalePreset(double horizontalMetresPerBlock, double[] curveRates, SeaBandsV2 seaV2) {
            this(horizontalMetresPerBlock, curveRates, seaV2, null);
        }

        TerrainScalePreset(double horizontalMetresPerBlock, double[] curveRates, SeaBandsV2 seaV2, double[] knots) {
            this.horizontalMetresPerBlock = horizontalMetresPerBlock;
            this.curveRates = curveRates;
            this.seaV2 = seaV2;
            this.knots = knots;
        }

        public double horizontalMetresPerBlock() {
            return horizontalMetresPerBlock;
        }

        /** v1 rates (ocean, lowland, midland, highland): the Standard generator's curve. */
        public double[] curveRates() {
            return curveRates.clone();
        }

        /** v1 knots (lowland top, highland base, shore / midland / highland blend half-widths). */
        public double[] curveKnots() {
            return knots != null ? knots.clone() : KNOTS.clone();
        }

        /** This preset's v2 sea bands. */
        public SeaBandsV2 seaV2() {
            return seaV2;
        }

        /** The height curve of a DaedalusTGM-Exp world at this scale created with {@code version} (null = current). */
        public HeightCurveSpec heightCurve(HeightCurveVersion version) {
            HeightCurveVersion v = HeightCurveVersion.orCurrent(version);
            SeaBandsV2 sea = seaV2;
            if (v == HeightCurveVersion.V1) {
                return new HeightCurveSpec(v, curveRates.clone(), curveKnots(), 0.0, sea.shelfBaseM(),
                        sea.shelfBlendM(), 0.0, sea.shallowBaseM(), sea.shallowBlendM());
            }
            double[] rates = curveRates.clone();
            rates[0] = sea.deepMetresPerBlock();
            double[] k = curveKnots();
            k[2] = sea.shoreBlendM();
            return new HeightCurveSpec(v, rates, k, sea.shelfMetresPerBlock(), sea.shelfBaseM(), sea.shelfBlendM(),
                    sea.shallowMetresPerBlock(), sea.shallowBaseM(), sea.shallowBlendM());
        }
    }

    /**
     * The sea bands of a height-curve v2 world: from the waterline down, shallows (finest), shelf, then the deep ocean,
     * blended with the same finite-support smoothstep as every band; the shore blend (land side) is narrowed to
     * {@code shoreBlendM} so the shallows hold their rate up to the waterline. Rates in metres per block, depths in
     * metres (negative = below sea level).
     */
    public record SeaBandsV2(double shallowMetresPerBlock, double shallowBaseM, double shallowBlendM,
                             double shelfMetresPerBlock, double shelfBaseM, double shelfBlendM,
                             double deepMetresPerBlock, double shoreBlendM) {
        /** 1:4's sea bands with the shallows and shelf rates times {@code rateScale} (1:2 = 0.5, 1:1 = 0.25) and its own
         *  deep-ocean rate (chosen per preset for trench headroom above the column floor). */
        public static SeaBandsV2 scaled(double rateScale, double deepMetresPerBlock) {
            return new SeaBandsV2(4.0 * rateScale, -24.0, 12.0, 6.0 * rateScale, -300.0, 150.0, deepMetresPerBlock,
                    10.0);
        }
    }

    /**
     * One height curve (metres -&gt; blocks) as TGMPipe's {@code height_curve.HeightCurve} reads it: the v1 rates and
     * knots plus the v2 sea bands ({@code shelfMetresPerBlock} / {@code shallowMetresPerBlock} 0 = none: the v1 curve).
     *
     * @param rates metres per block: ocean, lowland, midland, highland
     * @param knots metres: lowland top, highland base, shore / midland / highland blend half-widths
     */
    public record HeightCurveSpec(HeightCurveVersion version, double[] rates, double[] knots,
                                  double shelfMetresPerBlock, double shelfBaseM, double shelfBlendM,
                                  double shallowMetresPerBlock, double shallowBaseM, double shallowBlendM) {
        public HeightCurveSpec {
            rates = rates.clone();
            knots = knots.clone();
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

    /**
     * Column profile source of {@link Kind#PROFILE} worlds, for column cube {@code (cx, cz)} (32 x 32
     * columns, arrays {@code [lz * 32 + lx]}). Called on native generator threads, concurrently; may
     * block; must not call back into this generator. Water {@link #NO_WATER} = dry; a river void is
     * {@code riverRoof > riverFloor}; {@code riverFlow} -1 = none; biome = BiomeType ordinal.
     */
    @FunctionalInterface
    public interface ColumnProfiles {
        boolean fill(long cx, long cz, int[] height, int[] water, int[] riverFloor, int[] riverRoof,
                     byte[] biome, byte[] riverFlow, short[] carve);

        /**
         * As {@link #fill(long, long, int[], int[], int[], int[], byte[], byte[], short[])} plus the surface channels
         * (SBW ABI 5): {@code surface[slot * 1024 + lz * 32 + lx]}, pre-filled with 255 (no data) - a source that
         * leaves a slot alone changes nothing. Slots = {@code SurfaceChannel.slot()} / {@code SBW_SURF_*}.
         */
        default boolean fill(long cx, long cz, int[] height, int[] water, int[] riverFloor, int[] riverRoof,
                             byte[] biome, byte[] riverFlow, short[] carve, byte[] surface) {
            return fill(cx, cz, height, water, riverFloor, riverRoof, biome, riverFlow, carve);
        }
    }

    /** Generator configuration (worldgen.h sbw_gen_config). Defaults = sbw_config_defaults. */
    public static final class Config {
        public Kind kind = Kind.STANDARD;
        public long seed;
        public long minY = -384;
        public long maxY = 640;
        public int seaLevel = 64;
        public int flags = FLAG_PEAK_DAMP | FLAG_DEEP_LAYERS | FLAG_FEATURES;
        public TerrainScalePreset scale = TerrainScalePreset.ONE_TO_FOUR;
        /** Ids by {@link Block} ordinal (see {@link #registryBlockIds()}). */
        public short[] blockIds = new short[Block.values().length];
        /** cv block flags per game id (CV_BLOCK_*), for the column surface's sky value. */
        public short[] blockFlags = new short[0];
        public int waterLayer = -1;
        public int stateLayer = -1;
        public int snowLayer = -1;
        public short waterSourceValue = 16;
        /** Per river flow octant 0..7; 0 = plain source value. */
        public short[] waterRiverValues = new short[8];
        /** Stalagmite anchor states [((size - 1) * 2 + hanging) * 4 + facing]. */
        public short[] stalagmiteStates = new short[24];
        /** {upright part, hanging part}. */
        public short[] stalagmitePartStates = new short[2];
        /**
         * Wild blueberry bush stage states (SBW ABI 6): Mature, Berries_Unripe, Berries_Ripening, Berries_Ripe
         * ({@link com.stonebreak.world.voxel.BlockStateRegistry#blueberryWildStateIds()}); 0 = the bush has no state.
         */
        public short[] blueberryStates = new short[4];
        public int cacheColumns;
        /**
         * {@link #FLAG_BOULDERS}: id of the SBRB rock shape bank the world's boulders read (game resource
         * {@code worldgen/rocks/rock_bank_v<id>.sbrb}, registered on first use); 0 = procedural shapes only.
         */
        public int rockBank;
        /**
         * {@link Kind#STANDARD}: the world's Standard shape ({@link StandardShapeVersion#number()}, native
         * {@code standard_shape}); 1 = the 2026-11-01 shape. Shape 2 also needs its curve in {@link #curveRates} /
         * {@link #curveKnots} ({@code scale.heightCurve(V2)}): see {@code NativeTerrain.config}.
         */
        public int standardShape = 1;
        /** Height-curve rates / knots to send instead of the scale's v1 ones (null = {@code scale.curveRates()}). */
        public double[] curveRates;
        public double[] curveKnots;
        /** Required for {@link Kind#PROFILE}. */
        public ColumnProfiles profiles;
    }

    /** One column's facts (sbw_column_info). */
    public record ColumnInfo(int height, int carvedHeight, int waterLevel, int biome, int surfaceBlock,
                             int poolDepth, int tree, int top, float temperature, float moisture) {
    }

    /* ------------------------------------------------------------------------------ library */
    private static final Path LIBRARY_PATH = NativeLibraryLocator.locate(WorldgenLibraries.WORLDGEN);
    private static final String UNAVAILABLE_REASON = whyUnavailable();
    /** Added within ABI 7 (2026-12-02, terrain mapper): without it the mapper's Standard modes are blank. */
    private static final boolean HAS_PREVIEW_COLUMN = UNAVAILABLE_REASON == null && WorldgenAbi.API.has("sbw_preview_column");

    private static String whyUnavailable() {
        if (LIBRARY_PATH == null) {
            return "libstonebreak_worldgen not found";
        }
        if (!WorldgenAbi.API.available()) {
            return WorldgenAbi.API.failure();
        }
        int configSize = WorldgenAbi.sbw_config_size();
        if (configSize != sbw_gen_config.BYTES) {
            return "sbw_gen_config is " + configSize + " bytes (expected " + sbw_gen_config.BYTES + ")";
        }
        // Added within ABI 7 as well: a library built before them has the version, but not these.
        for (String name : List.of("sbw_lod_coarse", "sbw_lod_distance")) {
            if (!WorldgenAbi.API.has(name)) {
                return "failed to load: missing native symbol " + name + " at " + LIBRARY_PATH;
            }
        }
        return null;
    }

    /** The highest Standard shape the loaded library generates (1 without a library). */
    public static int standardShapeMax() {
        return isAvailable() ? WorldgenAbi.sbw_standard_shape_max() : 1;
    }

    /** True when the library loaded and passed its ABI handshake. */
    public static boolean isAvailable() {
        return UNAVAILABLE_REASON == null;
    }

    /** Why {@link #isAvailable()} is false (null when it is true). */
    public static String unavailableReason() {
        return UNAVAILABLE_REASON;
    }

    private static final java.util.Set<Integer> REGISTERED_BANKS = new java.util.HashSet<>();

    /**
     * Registers the rock shape bank {@code id} (resource {@code /worldgen/rocks/rock_bank_v<id>.sbrb}) with the native
     * library once per process.
     *
     * @throws IllegalStateException when the resource is missing or the library refuses it (a world must never fall
     *                               back to other shapes: its boulders are part of its identity)
     */
    public static synchronized void ensureRockBank(int id) {
        if (id == 0 || REGISTERED_BANKS.contains(id)) {
            return;
        }
        String resource = "/worldgen/rocks/rock_bank_v" + id + ".sbrb";
        byte[] data;
        try (java.io.InputStream in = NativeCubeGenerator.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("rock bank resource missing: " + resource);
            }
            data = in.readAllBytes();
        } catch (java.io.IOException e) {
            throw new IllegalStateException("rock bank unreadable: " + resource, e);
        }
        try (Arena a = Arena.ofConfined()) {
            MemorySegment seg = a.allocateFrom(ValueLayout.JAVA_BYTE, data);
            int r = WorldgenAbi.sbw_register_rock_bank(id, seg, data.length);
            if (r != 0) {
                throw new IllegalStateException("rock bank " + resource + " refused: " + lastError());
            }
        }
        REGISTERED_BANKS.add(id);
    }

    /** {@link Config#blockIds} from the game's runtime block registry (SBO numeric ids). */
    public static short[] registryBlockIds() {
        return blockIds(name -> BlockType.valueOf(name).getId());
    }

    public static short[] blockIds(ToIntFunction<String> idOf) {
        Block[] roles = Block.values();
        short[] ids = new short[roles.length];
        for (Block role : roles) {
            ids[role.ordinal()] = (short) idOf.applyAsInt(role.name());
        }
        return ids;
    }

    /* ---------------------------------------------------------------------------- instance */
    private final Arena arena = Arena.ofShared();
    private final MemorySegment generator;
    private final ColumnProfiles profiles;
    private boolean closed;

    private NativeCubeGenerator(Config config) {
        if (!isAvailable()) {
            throw new IllegalStateException("native cube generator unavailable: " + UNAVAILABLE_REASON);
        }
        this.profiles = config.profiles;
        MemorySegment cfg = sbw_gen_config.allocate(arena);
        WorldgenAbi.sbw_config_defaults(cfg);
        sbw_gen_config.set_kind(cfg, config.kind.ordinal());
        sbw_gen_config.set_seed(cfg, config.seed);
        sbw_gen_config.set_min_y(cfg, config.minY);
        sbw_gen_config.set_max_y(cfg, config.maxY);
        sbw_gen_config.set_sea_level(cfg, config.seaLevel);
        sbw_gen_config.set_flags(cfg, config.flags);
        sbw_gen_config.set_horizontal_m_per_block(cfg, config.scale.horizontalMetresPerBlock());
        double[] rates = config.curveRates != null ? config.curveRates.clone() : config.scale.curveRates();
        double[] knots = config.curveKnots != null ? config.curveKnots.clone() : config.scale.curveKnots();
        for (int i = 0; i < 4; i++) sbw_gen_config.set_curve_rates(cfg, i, rates[i]);
        for (int i = 0; i < 5; i++) sbw_gen_config.set_curve_knots(cfg, i, knots[i]);
        if (config.blockFlags.length > 0) {
            sbw_gen_config.set_block_flags(cfg, arena.allocateFrom(ValueLayout.JAVA_SHORT, config.blockFlags));
            sbw_gen_config.set_block_flags_count(cfg, config.blockFlags.length);
        }
        sbw_gen_config.set_water_layer(cfg, config.waterLayer);
        sbw_gen_config.set_state_layer(cfg, config.stateLayer);
        sbw_gen_config.set_snow_layer(cfg, config.snowLayer);
        if (config.kind == Kind.PROFILE) {
            if (config.profiles == null) {
                throw new IllegalArgumentException("PROFILE kind needs Config.profiles");
            }
            sbw_gen_config.set_column_fn(cfg, WorldgenAbi.sbw_column_fn.pointer(this::fillProfile, arena));
        }
        sbw_gen_config.set_cache_columns(cfg, config.cacheColumns);
        sbw_gen_config.set_water_source_value(cfg, (char) config.waterSourceValue);
        copyShorts(cfg, sbw_gen_config.water_river_values, config.waterRiverValues, 8);
        copyShorts(cfg, sbw_gen_config.stalagmite_states, config.stalagmiteStates, 24);
        copyShorts(cfg, sbw_gen_config.stalagmite_part_states, config.stalagmitePartStates, 2);
        copyShorts(cfg, sbw_gen_config.block_ids, config.blockIds, WorldgenAbi.SBW_BLOCK_CAP);
        copyShorts(cfg, sbw_gen_config.blueberry_states, config.blueberryStates, 4);
        if ((config.flags & FLAG_BOULDERS) != 0 && config.rockBank != 0) {
            ensureRockBank(config.rockBank);
            sbw_gen_config.set_rock_bank(cfg, (char) config.rockBank);
        }
        if (config.kind == Kind.STANDARD && config.standardShape > 1) {
            // A library older than the shape would ignore the field and silently build shape 1 terrain into a shape-2
            // world (a seam in its saves): refuse instead.
            if (standardShapeMax() < config.standardShape) {
                arena.close();
                throw new IllegalStateException("libstonebreak_worldgen at " + LIBRARY_PATH + " generates Standard shapes"
                    + " up to " + standardShapeMax() + ", the world needs " + config.standardShape
                    + " (rebuild stonebreak-game/native)");
            }
            sbw_gen_config.set_standard_shape(cfg, (char) config.standardShape);
        }
        MemorySegment created = WorldgenAbi.sbw_cv_generator_create(cfg);
        if (created.address() == 0L) {
            arena.close();
            throw new IllegalArgumentException("sbw_cv_generator_create failed: " + lastError());
        }
        this.generator = created;
    }

    /** Creates a generator; the config arrays are copied, the profile source is kept. */
    public static NativeCubeGenerator create(Config config) {
        return new NativeCubeGenerator(config);
    }

    private static void copyShorts(MemorySegment seg, long offset, short[] values, int count) {
        MemorySegment.copy(values, 0, seg, ValueLayout.JAVA_SHORT, offset, Math.min(count, values.length));
    }

    /**
     * One thread's profile buffers (2026-11-20): the upcall used to allocate ~30 KB of fresh arrays per column cube,
     * a quarter of a Daedalus session's allocation. Cleared before every use, so profiles see exactly what fresh arrays
     * gave them; a re-entrant call on the same thread gets fresh arrays.
     */
    private static final class ProfileScratch {
        final int[] height = new int[1024], water = new int[1024], floor = new int[1024], roof = new int[1024];
        final byte[] biome = new byte[1024], flow = new byte[1024];
        final short[] carve = new short[1024];
        final byte[] surface = new byte[SURFACE_SLOTS * 1024];
        boolean inUse;

        ProfileScratch reset() {
            java.util.Arrays.fill(height, 0);
            java.util.Arrays.fill(water, 0);
            java.util.Arrays.fill(floor, 0);
            java.util.Arrays.fill(roof, 0);
            java.util.Arrays.fill(biome, (byte) 0);
            java.util.Arrays.fill(flow, (byte) 0);
            java.util.Arrays.fill(carve, (short) 0);
            java.util.Arrays.fill(surface, (byte) 0xFF);
            return this;
        }
    }

    private static final ThreadLocal<ProfileScratch> PROFILE_SCRATCH = ThreadLocal.withInitial(ProfileScratch::new);

    /** The upcall: never lets an exception unwind into native code. */
    private int fillProfile(MemorySegment user, long cx, long cz, MemorySegment out) {
        if (isClosing()) {
            return 0;   // closing: fail fast so the calls in flight (and the prefetch helpers) wind down
        }
        ProfileScratch shared = PROFILE_SCRATCH.get();
        ProfileScratch s = shared.inUse ? new ProfileScratch().reset() : shared.reset();
        s.inUse = true;
        try {
            int[] height = s.height, water = s.water, floor = s.floor, roof = s.roof;
            byte[] biome = s.biome, flow = s.flow;
            short[] carve = s.carve;
            byte[] surface = s.surface;
            if (!profiles.fill(cx, cz, height, water, floor, roof, biome, flow, carve, surface)) {
                return 0;
            }
            MemorySegment p = out.reinterpret(sbw_column_profile.BYTES);
            MemorySegment.copy(height, 0, p, ValueLayout.JAVA_INT, sbw_column_profile.height, 1024);
            MemorySegment.copy(water, 0, p, ValueLayout.JAVA_INT, sbw_column_profile.water, 1024);
            MemorySegment.copy(floor, 0, p, ValueLayout.JAVA_INT, sbw_column_profile.river_floor, 1024);
            MemorySegment.copy(roof, 0, p, ValueLayout.JAVA_INT, sbw_column_profile.river_roof, 1024);
            MemorySegment.copy(biome, 0, p, ValueLayout.JAVA_BYTE, sbw_column_profile.biome, 1024);
            MemorySegment.copy(flow, 0, p, ValueLayout.JAVA_BYTE, sbw_column_profile.river_flow, 1024);
            MemorySegment.copy(carve, 0, p, ValueLayout.JAVA_SHORT, sbw_column_profile.carve, 1024);
            MemorySegment.copy(surface, 0, p, ValueLayout.JAVA_BYTE, sbw_column_profile.surface, SURFACE_SLOTS * 1024);
            return 1;
        } catch (Throwable t) {
            return 0;
        } finally {
            s.inUse = false;
        }
    }

    /** The {@code const cv_generator*} for {@code cv_stream_desc.generator}; valid until {@link #close()}. */
    public MemorySegment generator() {
        ensureOpen();
        return generator;
    }

    public static String lastError() {
        try {
            return WorldgenAbi.sbw_last_error().reinterpret(4096).getString(0);
        } catch (Throwable t) {
            return String.valueOf(t);
        }
    }

    /** Never-generated surface of column cube (cx, cz): sky[1024], top[1024]; false when unknown. */
    public boolean columnSurface(long cx, long cz, long[] sky, long[] top) {
        enter();
        try (Arena a = Arena.ofConfined()) {
            MemorySegment s = a.allocate(ValueLayout.JAVA_LONG, 1024), t = a.allocate(ValueLayout.JAVA_LONG, 1024);
            int r = WorldgenAbi.sbw_column_surface(generator, cx, cz, s, t);
            if (r != 1) return false;
            MemorySegment.copy(s, ValueLayout.JAVA_LONG, 0, sky, 0, 1024);
            MemorySegment.copy(t, ValueLayout.JAVA_LONG, 0, top, 0, 1024);
            return true;
        } finally {
            exit();
        }
    }

    /**
     * Column probe over a count x count grid at (x0 + ix*stride, z0 + iz*stride), indexed
     * [ix*count + iz] (TerrainGenerator.sampleColumns / sampleRawColumns). Outputs other than heights
     * may be null; trees are 0 or (kind + 1) | trunkHeight &lt;&lt; 8; surfaces are block ids.
     */
    public void sampleColumns(long x0, long z0, int count, int stride, boolean carved, int[] outHeights,
                              int[] outWater, short[] outSurface, int[] outTrees) {
        enter();
        int n = count * count;
        try (Arena a = Arena.ofConfined()) {
            MemorySegment h = a.allocate(ValueLayout.JAVA_INT, n);
            MemorySegment w = outWater == null ? MemorySegment.NULL : a.allocate(ValueLayout.JAVA_INT, n);
            MemorySegment s = outSurface == null ? MemorySegment.NULL : a.allocate(ValueLayout.JAVA_SHORT, n);
            MemorySegment t = outTrees == null ? MemorySegment.NULL : a.allocate(ValueLayout.JAVA_INT, n);
            int r = WorldgenAbi.sbw_sample_columns(generator, x0, z0, count, stride, carved ? SAMPLE_CARVED : 0,
                h, w, s, t);
            check(r, "sbw_sample_columns");
            MemorySegment.copy(h, ValueLayout.JAVA_INT, 0, outHeights, 0, n);
            if (outWater != null) MemorySegment.copy(w, ValueLayout.JAVA_INT, 0, outWater, 0, n);
            if (outSurface != null) MemorySegment.copy(s, ValueLayout.JAVA_SHORT, 0, outSurface, 0, n);
            if (outTrees != null) MemorySegment.copy(t, ValueLayout.JAVA_INT, 0, outTrees, 0, n);
        } finally {
            exit();
        }
    }

    /**
     * Blocks from the nearest viewer to what the far terrain's call running on this thread asks for
     * ({@code cv_generator.lod_surface}), or -1 when none is.
     */
    public static int lodDistance() {
        return WorldgenAbi.sbw_lod_distance();
    }

    /**
     * The far terrain asks {@code coarse} for cells of at least {@code minCell} blocks instead of this generator; at most two
     * such, before it asks. {@code coarse} must be closed after everything that reads the far terrain.
     */
    public void lodCoarse(int minCell, NativeCubeGenerator coarse) {
        enter();
        try {
            check(WorldgenAbi.sbw_lod_coarse(generator, minCell, coarse.generator()), "sbw_lod_coarse");
        } finally {
            exit();
        }
    }

    /** Shape fields {@link #previewColumn} reports, in order (native {@code SBW_PREVIEW_*}). */
    public static final int PREVIEW_ELEVATION = WorldgenAbi.SBW_PREVIEW_ELEVATION, PREVIEW_CONTINENT = WorldgenAbi.SBW_PREVIEW_CONTINENT,
        PREVIEW_LAND = WorldgenAbi.SBW_PREVIEW_LAND, PREVIEW_RANGES = WorldgenAbi.SBW_PREVIEW_RANGES,
        PREVIEW_HILLINESS = WorldgenAbi.SBW_PREVIEW_HILLINESS, PREVIEW_RUGGEDNESS = WorldgenAbi.SBW_PREVIEW_RUGGEDNESS,
        PREVIEW_TEMPERATURE = WorldgenAbi.SBW_PREVIEW_TEMPERATURE, PREVIEW_MOISTURE = WorldgenAbi.SBW_PREVIEW_MOISTURE,
        PREVIEW_FIELDS = WorldgenAbi.SBW_PREVIEW_FIELDS;

    /** True when the library has {@code sbw_preview_column} (the terrain mapper's Standard modes). */
    public static boolean hasPreviewColumn() {
        return HAS_PREVIEW_COLUMN;
    }

    /**
     * Terrain-mapper preview of one Standard column without building its tile: {@code outInts[4]} = surface height,
     * water level ({@link #NO_WATER} dry), biome ({@code BiomeType} ordinal), river flow octant (0..7, -1 none);
     * {@code outFields[PREVIEW_FIELDS]} = the shape's fields ({@code PREVIEW_*}). {@code hydro}: the world's own
     * column (rivers and lakes; an 8,192-block region is built on first touch); otherwise the pointwise shape with the
     * world's sea / lake answer and lake beds from the native sea-only lattice (no rivers; far zoom). Either
     * output may be null. Requires {@link #hasPreviewColumn()}.
     */
    public void previewColumn(long x, long z, boolean hydro, int[] outInts, float[] outFields) {
        if (!HAS_PREVIEW_COLUMN) {
            throw new IllegalStateException("sbw_preview_column is missing: rebuild stonebreak-game/native");
        }
        enter();
        try (Arena a = Arena.ofConfined()) {
            MemorySegment i = outInts == null ? MemorySegment.NULL : a.allocate(ValueLayout.JAVA_INT, 4);
            MemorySegment f = outFields == null ? MemorySegment.NULL : a.allocate(ValueLayout.JAVA_FLOAT, PREVIEW_FIELDS);
            int r = WorldgenAbi.sbw_preview_column(generator, x, z, hydro ? 1 : 0, i, f);
            check(r, "sbw_preview_column");
            if (outInts != null) MemorySegment.copy(i, ValueLayout.JAVA_INT, 0, outInts, 0, 4);
            if (outFields != null) MemorySegment.copy(f, ValueLayout.JAVA_FLOAT, 0, outFields, 0, PREVIEW_FIELDS);
        } finally {
            exit();
        }
    }

    public ColumnInfo queryColumn(long x, long z) {
        enter();
        try (Arena a = Arena.ofConfined()) {
            MemorySegment o = sbw_column_info.allocate(a);
            int r = WorldgenAbi.sbw_query_column(generator, x, z, o);
            check(r, "sbw_query_column");
            return new ColumnInfo(sbw_column_info.get_height(o), sbw_column_info.get_carved_height(o),
                sbw_column_info.get_water_level(o), sbw_column_info.get_biome(o), sbw_column_info.get_surface_block(o),
                sbw_column_info.get_pool_depth(o), sbw_column_info.get_tree(o), sbw_column_info.get_top(o),
                sbw_column_info.get_temperature(o), sbw_column_info.get_moisture(o));
        } finally {
            exit();
        }
    }

    /** A negative native result as an exception: {@link TerrainClosedException} once the generator is closing. */
    private void check(int r, String what) {
        if (r < 0) {
            String error = lastError();
            if (isClosing()) {
                throw new TerrainClosedException(what + " refused: generator closing (" + error + ")");
            }
            throw new IllegalStateException(what + " failed: " + error);
        }
    }

    private void ensureOpen() {
        if (closed || isClosing()) {
            throw new TerrainClosedException("generator closed");
        }
    }

    /* ---------------------------------------------------------------------------- lifetime gate */
    // Every Java call into the native generator holds the gate (enter/exit); close() refuses new calls, waits for the
    // ones in flight and only then destroys the generator. The weather relief thread, debug and spawn
    // queries all run on their own threads and outlive their owners' shutdown calls by design (an executor that does
    // not stop in time is abandoned, the relief thread is never joined): without the gate a call in flight at quit ran
    // on a freed generator (SIGSEGV in Generator::base / buildCarve, 2026-11-19).

    /** Sign bit of {@link #calls}: the generator is closing (new calls are refused). */
    private static final int CLOSING = Integer.MIN_VALUE;
    /** How long close() waits for calls in flight before giving up on freeing the generator (it is leaked then). */
    private static final long CLOSE_DRAIN_NANOS = java.util.concurrent.TimeUnit.SECONDS.toNanos(
        Long.getLong("stonebreak.worldgen.closeDrainSeconds", 30L));
    /** Calls in flight (low 31 bits) | {@link #CLOSING}. */
    private final java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();

    /** Admits one call, or throws {@link TerrainClosedException} once {@link #close} began. Pair with exit(). */
    private void enter() {
        for (;;) {
            int s = calls.get();
            if (s < 0) {
                throw new TerrainClosedException("generator closed");
            }
            if (calls.compareAndSet(s, s + 1)) {
                return;
            }
        }
    }

    private void exit() {
        if (calls.decrementAndGet() == CLOSING) {
            synchronized (calls) {
                calls.notifyAll();
            }
        }
    }

    /** True once {@link #beginClose} or {@link #close} ran: every new call is refused. */
    public boolean isClosing() {
        return calls.get() < 0;
    }

    /** Calls in flight right now (tests, diagnostics). */
    int callsInFlight() {
        return calls.get() & ~CLOSING;
    }

    /**
     * Starts closing without waiting: new calls are refused with {@link TerrainClosedException} and the profile
     * upcall fails fast, so calls in flight wind down. The owner then closes the profile source (which unblocks
     * upcalls waiting on it) and calls {@link #close()}. Idempotent.
     */
    public void beginClose() {
        calls.getAndUpdate(s -> s | CLOSING);
    }

    /**
     * Destroys the native generator, then frees the upcall stub - after refusing new calls and waiting for the
     * calls in flight to return. A call that does not return within {@code stonebreak.worldgen.closeDrainSeconds}
     * (default 30) leaves the generator and its upcall stub allocated (leaked, never freed under a running call).
     * The engine streamer that uses {@link #generator()} must be closed before.
     */
    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        beginClose();
        if (!awaitDrained()) {
            org.slf4j.LoggerFactory.getLogger(NativeCubeGenerator.class).error(
                "Native generator still has {} call(s) in flight after {} s; leaking it instead of freeing it under "
                    + "them", callsInFlight(), java.util.concurrent.TimeUnit.NANOSECONDS.toSeconds(CLOSE_DRAIN_NANOS));
            return;
        }
        try {
            WorldgenAbi.sbw_cv_generator_destroy(generator);
        } finally {
            arena.close();
        }
    }

    /** Waits until no call is in flight; false on timeout. Interrupts are kept for the caller, not obeyed. */
    private boolean awaitDrained() {
        long deadline = System.nanoTime() + CLOSE_DRAIN_NANOS;
        boolean interrupted = false;
        try {
            synchronized (calls) {
                while (calls.get() != CLOSING) {
                    long left = deadline - System.nanoTime();
                    if (left <= 0) {
                        return false;
                    }
                    try {
                        calls.wait(Math.max(1L, Math.min(250L, left / 1_000_000L)));
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                return true;
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
