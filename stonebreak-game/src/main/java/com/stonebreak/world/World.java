package com.stonebreak.world;

import com.openmason.engine.voxel.world.CubePos;
import com.openmason.engine.voxel.world.CubeStore;
import com.openmason.engine.voxel.world.CubeStream;
import com.openmason.engine.voxel.world.CubeWorld;
import com.openmason.engine.voxel.world.StreamBudget;
import com.openmason.engine.voxel.world.StreamCenter;
import com.openmason.engine.voxel.world.StreamMesh;
import com.openmason.engine.voxel.world.StreamStats;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.WorldAbi;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.core.Game;
import com.stonebreak.world.chunk.ChunkWaterLayer;
import com.stonebreak.world.chunk.Cube;
import com.stonebreak.world.fastlod.OctreeLod;
import com.stonebreak.world.generation.ClimateLayout;
import com.stonebreak.world.generation.HeightCurveVersion;
import com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset;
import com.stonebreak.world.generation.NativeTerrain;
import com.stonebreak.world.generation.TerrainGenerator;
import com.stonebreak.world.generation.TerrainGeneratorType;
import com.stonebreak.world.operations.WorldConfiguration;
import com.stonebreak.world.voxel.BlockIds;
import com.stonebreak.world.voxel.BlockStateRegistry;
import com.stonebreak.world.voxel.CubeEvents;
import com.stonebreak.world.voxel.CubeRenderAssets;
import com.stonebreak.world.voxel.StonebreakBlockTable;
import com.stonebreak.world.voxel.VoxelLayers;
import org.joml.Vector3f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A Stonebreak world over the Open Mason native cubic voxel runtime (Stonebreak #447, OpenMason #89 G5).
 *
 * <p><b>Storage.</b> Blocks and per-cell game layers (water, block-state ids, snow - {@link VoxelLayers}) live
 * in one native {@link CubeWorld} ({@link #voxels()}): 32^3 cubes, 64-bit block coordinates, Y in
 * [{@link WorldConfiguration#MIN_Y}, {@link WorldConfiguration#MAX_Y}). What exists is decided by one native
 * {@link CubeStream} ({@link #stream()}): on the authoritative (server / singleplayer-host) world it generates
 * with the game's native generator ({@link NativeTerrain}) and loads/saves through a {@link CubeStore} in the
 * world directory; on a client render world it is REMOTE (cubes arrive from the server through
 * {@code voxels().decode}). A DETACHED world (tests, tools) has neither stream nor store: cubes are created on
 * demand by writes, and never-written space is known air (its surface callback answers the floor).
 *
 * <p><b>Threads.</b> Block reads are thread-safe. Writes, {@link #tickStream()} and every event callback
 * belong to the OWNER thread (client: the main/GL thread; server: the tick thread).
 *
 * <p><b>Known air.</b> {@link #getBlockAt} answers AIR outside the bounds, in known air (a missing cube above
 * its column's top) and for unknown (unloaded) cells; {@link #getBlockIdAt}/{@link #isLoaded}/{@link #isKnown}
 * tell them apart.
 *
 * <p>The full Phase 3 API (what every 3B agent codes against) is listed in
 * {@code Dev Working/docs/Cubic-Voxel-Runtime.md}, section "Phase 3 API".
 */
public class World {

    private static final Logger LOGGER = LoggerFactory.getLogger(World.class);

    /**
     * Detail radius in blocks (Stonebreak VRAM pass 2026-11-22): within it relief blocks ({@code BlockFlags.DETAIL}:
     * ore nuggets) mesh as their full model, beyond it as plain cube faces (16 B/face instead of ~20 KB per
     * exposed ore face). The nuggets stick out at most 0.11 blocks, ~1-2 px at 48 blocks. Negative = models
     * everywhere (the pre-2026-11-22 look). {@code -Dstonebreak.detailRadius}.
     */
    static final int DETAIL_RADIUS = Integer.getInteger("stonebreak.detailRadius", 48);

    /** How a world is built. */
    public enum Mode {
        /** Authoritative: native generator stream (+ store when persisted). */
        SERVER,
        /** Client render view: REMOTE stream, cubes from the server. */
        CLIENT,
        /** No stream, no store: cubes are created by writes (tests, tools, the battle arena). */
        DETACHED
    }

    /**
     * Default per-tick stream budget. Installs are the owner-thread cost of a generating/loading (SERVER) stream:
     * the native swap is ~8-15 us, the game's INSTALLED handling (blob decode, physics, sims, registries,
     * listeners) adds to it; {@value #DEFAULT_MAX_INSTALLS} keeps the server tick's stream step around a
     * millisecond during a cold load (measured: see {@code WorldStreamBudgetTest}). A REMOTE (client) stream's
     * installs are the network decodes, budgeted per frame by the network layer instead; meshes / mesh bytes bound
     * the client's per-frame GPU uploads.
     */
    public static final int DEFAULT_MAX_INSTALLS = 48;
    public static final StreamBudget DEFAULT_BUDGET = new StreamBudget(DEFAULT_MAX_INSTALLS, 96, 16L << 20, 64);
    /** Surface band kept loaded around each column's top (blocks below / above). */
    public static final int BAND_BELOW = 16;
    public static final int BAND_ABOVE = 8;
    /** File of the block-state table next to the cube store. */
    public static final String BLOCK_STATES_FILE = "block_states.txt";

    // Configuration and core systems
    private final WorldConfiguration config;
    private final Mode mode;
    private final long seed;
    private final TerrainGeneratorType generatorType;
    private final TerrainScalePreset terrainScale;
    private final ClimateLayout climateLayout;
    private final HeightCurveVersion heightCurve;
    /** World features (boulders, ...) of a DIFFUSION world: part of its identity, like the height curve. */
    private final com.stonebreak.world.generation.WorldFeatureVersion worldFeatures;
    /** The Standard shape of a STANDARD world (saved in world.json; DIFFUSION worlds ignore it). */
    private final com.stonebreak.world.generation.StandardShapeVersion standardShape;
    private final BlockStateRegistry blockStates = new BlockStateRegistry();
    private final WorldRandom random = WorldRandom.fresh();
    private volatile boolean streamHeld;
    private final CubeWorld voxels;
    private final CubeStream stream;
    private final CubeStore store;
    private final Path storeDir;
    private volatile NativeTerrain terrain;
    private final Object terrainLock = new Object();
    /**
     * Where a render-view world borrows its terrain (2026-11-20): singleplayer / host = the integrated server's world,
     * whose terrain has the same identity, so the client does not build a second generator with its own tile caches
     * (~450 MB of Daedalus tiles + coarse generators). Null, or a supplier answering null, = build its own.
     */
    private volatile java.util.function.Supplier<World> terrainSource;
    /** {@link #terrain} belongs to the source world: never closed here. */
    private boolean terrainBorrowed;
    private volatile StreamBudget budget = DEFAULT_BUDGET;

    /** libstonebreak's {@code sbg_world}: the cubes, every way a cell changes, and what changes by itself. */
    private final MemorySegment world;
    /** The cubes somebody asked for, so that a loaded one is always the same object. */
    private final Map<CubePos, Cube> cubes = new ConcurrentHashMap<>();
    /**
     * Held by whoever ticks, saves or closes this world. Its owner thread does all three, so nobody waits; but when the server thread hangs, the game
     * saves and closes from another thread, and the native world may not be walked or freed under a tick.
     */
    private final java.util.concurrent.locks.ReentrantLock owner = new java.util.concurrent.locks.ReentrantLock();
    private static final long PATIENCE_SECONDS = 20;
    /** The stream is ticking: an event that fails is logged, and the others go on. */
    private boolean streaming;
    private final Set<CubePos> readyColumns = ConcurrentHashMap.newKeySet();

    private final SnowLayerManager snowLayerManager;
    /** What this world's furnaces, campfires, chests and meat racks hold. A server's world and a client's have their own. */
    private final com.stonebreak.blocks.container.Containers containers;
    /** Goblin camps in this world; only ever populated on authoritative worlds. */
    private final com.stonebreak.mobs.goblin.camp.CampRegistry goblinCamps;
    /** Dire Vulture nests in this world; only ever populated on authoritative worlds. */
    private final com.stonebreak.mobs.vulture.nest.VultureNestRegistry vultureNests;
    private final com.stonebreak.blocks.anim.AnimatedBlockRegistry animatedBlockRegistry =
            new com.stonebreak.blocks.anim.AnimatedBlockRegistry();
    private final com.stonebreak.rendering.lighting.RememberedLights rememberedLights =
            new com.stonebreak.rendering.lighting.RememberedLights();

    private final com.stonebreak.blocks.cactus.CactusContactSystem cactusContact;
    private final com.stonebreak.blocks.palisade.SpikeContactSystem spikeContact;

    // The one-off sounds made in this world lately, for its mobs' hearing (#321). Only the
    // authoritative world's mobs listen; on a render world nothing posts and nothing reads.
    // Created on first use: test worlds are built without running this class's initialisers.
    private com.stonebreak.mobs.entities.ai.perception.NoiseBus noiseBus;

    // Daylight 0..1 for its mobs' sight (#321). The server level binds its clock; full light
    // until then (and on worlds with no clock: tests, render views).
    private volatile java.util.function.DoubleSupplier daylightSource;
    /** The server's clock (absolute ticks), for simulation that must read world time; null on clients. */
    private volatile java.util.function.LongSupplier worldTicksSource;

    // How thick the Shade's night fog is, 0..1, for the creatures that hunt in it. The server level
    // binds its clock; none (0) until then, so unbound worlds have no fog-born spawns.
    private volatile java.util.function.DoubleSupplier nightFogSource;
    /** The far terrain of a rendered world, made by its renderer; null before that and once closed. */
    private volatile OctreeLod octreeLod;

    // Event listeners (Phase 3 API).
    private volatile java.util.function.Consumer<CubePos> localCubeListener;
    private final List<CubeEvents.InstallListener> installListeners = new CopyOnWriteArrayList<>();
    private final List<CubeEvents.UnloadPendingHook> unloadPendingHooks = new CopyOnWriteArrayList<>();
    private final List<CubeEvents.SaveHook> saveHooks = new CopyOnWriteArrayList<>();
    /** Serializes {@link #commitCubes()} (block-state file + store commit) between save threads. */
    private final Object commitLock = new Object();
    private final List<CubeEvents.UnloadListener> unloadListeners = new CopyOnWriteArrayList<>();
    private final List<CubeEvents.MeshConsumer> meshConsumers = new CopyOnWriteArrayList<>();
    private final List<CubeEvents.ChangeListener> changeListeners = new CopyOnWriteArrayList<>();
    private final List<CubeEvents.ColumnReadinessListener> readinessListeners = new CopyOnWriteArrayList<>();

    /** Mob path searching, which is the native world's: this is its door, once there is one. */
    private volatile com.stonebreak.mobs.entities.ai.nav.PathfindingService pathfinding;
    /** Set once {@link #cleanup()} has run, so a late caller cannot resurrect a torn-down world's service. */
    private volatile boolean cleanedUp;

    // World spawn position
    private Vector3f spawnPosition = new Vector3f(0, 100, 0);

    private volatile com.stonebreak.mobs.entities.EntitySpawner entitySpawner;
    private volatile com.stonebreak.mobs.entities.EntityManager entityManager;
    private volatile com.stonebreak.mobs.entities.ai.behavior.PlayerLocator playerLocator =
        com.stonebreak.mobs.entities.ai.behavior.PlayerLocator.NONE;
    /** The same as libstonebreak asks it; it goes with this world. */
    @SuppressWarnings({"unused", "FieldCanBeLocal"})
    private com.stonebreak.mobs.entities.ai.behavior.PlayerRoster playerRoster;

    /** Authoritative simulation mutations reported for replication (headless server world only). */
    private final ServerMutationSinks serverSinks = new ServerMutationSinks();

    // Client stream center bookkeeping (only re-plan when the viewer moved a block or the radii changed).
    private StreamCenter lastClientCenter;
    private volatile List<StreamCenter> streamCenters = List.of();

    public ServerMutationSinks serverSinks() {
        return serverSinks;
    }

    // ===== construction ==========================================================================================

    /**
     * Test constructor kept for subclasses (TestWorld, BattleTestWorld): always DETACHED now (the flag
     * used to choose a GL-backed world).
     */
    protected World(WorldConfiguration config, long seed, boolean testMode) {
        this(config, seed, testMode, TerrainGeneratorType.STANDARD);
    }

    protected World(WorldConfiguration config, long seed, boolean testMode, TerrainGeneratorType generatorType) {
        this(Mode.DETACHED, config, seed, generatorType, TerrainScalePreset.ONE_TO_FOUR, ClimateLayout.DEFAULT, null,
            null, null, null, false);
    }

    /**
     * The authoritative world. {@code worldDir} = the world's save directory (its cube store opens in
     * {@code <worldDir>/cubes}, holding cube + column records and the block-state table), or null for an
     * unsaved world.
     */
    public static World createHeadless(WorldConfiguration config, long seed, TerrainGeneratorType generatorType,
                                       TerrainScalePreset scale, Path worldDir) {
        return createHeadless(config, seed, generatorType, scale, worldDir, false);
    }

    /**
     * {@link #createHeadless(WorldConfiguration, long, TerrainGeneratorType, TerrainScalePreset, Path)} choosing
     * whether its stream builds GPU meshes. The server / integrated world never does ({@code CubeStream.NO_MESH}:
     * no mesh jobs, no REMESHED events; COLUMN_READY = band installed and complete); {@code buildMeshes} is for
     * headless benches that measure meshes of generated terrain (chunk lab).
     */
    public static World createHeadless(WorldConfiguration config, long seed, TerrainGeneratorType generatorType,
                                       TerrainScalePreset scale, Path worldDir, boolean buildMeshes) {
        return createHeadless(config, seed, generatorType, scale, ClimateLayout.DEFAULT, worldDir, buildMeshes);
    }

    /**
     * The authoritative world with the climate {@code layout} (part of the world's identity, like the seed; only
     * DIFFUSION worlds use it), choosing whether its stream builds GPU meshes. See
     * {@link #createHeadless(WorldConfiguration, long, TerrainGeneratorType, TerrainScalePreset, Path)}.
     */
    public static World createHeadless(WorldConfiguration config, long seed, TerrainGeneratorType generatorType,
                                       TerrainScalePreset scale, ClimateLayout layout, Path worldDir,
                                       boolean buildMeshes) {
        return createHeadless(config, seed, generatorType, scale, layout, null, worldDir, buildMeshes);
    }

    /**
     * The authoritative world created with the height curve {@code curve} (part of the world's identity, like the
     * seed; null = {@link HeightCurveVersion#CURRENT}, a saved world passes its own; only DIFFUSION worlds use it).
     * See {@link #createHeadless(WorldConfiguration, long, TerrainGeneratorType, TerrainScalePreset, ClimateLayout,
     * Path, boolean)}.
     */
    public static World createHeadless(WorldConfiguration config, long seed, TerrainGeneratorType generatorType,
                                       TerrainScalePreset scale, ClimateLayout layout, HeightCurveVersion curve,
                                       Path worldDir, boolean buildMeshes) {
        return createHeadless(config, seed, generatorType, scale, layout, curve, null, worldDir, buildMeshes);
    }

    /**
     * The authoritative world created with the feature set {@code features} (boulders, ...; part of the world's
     * identity: null = {@link com.stonebreak.world.generation.WorldFeatureVersion#CURRENT}, a saved world passes its own; only DIFFUSION worlds use it).
     */
    public static World createHeadless(WorldConfiguration config, long seed, TerrainGeneratorType generatorType,
                                       TerrainScalePreset scale, ClimateLayout layout, HeightCurveVersion curve,
                                       com.stonebreak.world.generation.WorldFeatureVersion features,
                                       Path worldDir, boolean buildMeshes) {
        return createHeadless(config, seed, generatorType, scale, layout, curve, features, null, worldDir,
            buildMeshes);
    }

    /**
     * The authoritative world created with the Standard shape {@code standard} (part of a STANDARD world's identity:
     * null = {@link com.stonebreak.world.generation.StandardShapeVersion#CURRENT}, a saved world passes its own).
     */
    public static World createHeadless(WorldConfiguration config, long seed, TerrainGeneratorType generatorType,
                                       TerrainScalePreset scale, ClimateLayout layout, HeightCurveVersion curve,
                                       com.stonebreak.world.generation.WorldFeatureVersion features,
                                       com.stonebreak.world.generation.StandardShapeVersion standard,
                                       Path worldDir, boolean buildMeshes) {
        return new World(Mode.SERVER, config, seed, generatorType, scale, layout, curve, features, standard, worldDir,
            buildMeshes);
    }

    /**
     * A client render-view world: REMOTE stream (cubes arrive from the server, 3B-N), no simulation, no
     * persistence. Its {@link #terrain()} (native generator, same seed) only serves the far terrain and queries.
     */
    public static World createClientView(WorldConfiguration config, long seed, TerrainGeneratorType generatorType) {
        return createClientView(config, seed, generatorType, TerrainScalePreset.ONE_TO_FOUR);
    }

    public static World createClientView(WorldConfiguration config, long seed, TerrainGeneratorType generatorType,
                                         TerrainScalePreset scale) {
        return createClientView(config, seed, generatorType, scale, ClimateLayout.DEFAULT);
    }

    /** A client render-view world of a server world at {@code scale} with the climate {@code layout}. */
    public static World createClientView(WorldConfiguration config, long seed, TerrainGeneratorType generatorType,
                                         TerrainScalePreset scale, ClimateLayout layout) {
        return createClientView(config, seed, generatorType, scale, layout, null);
    }

    /** A client render-view world of a server world created with the height curve {@code curve} (null = current). */
    public static World createClientView(WorldConfiguration config, long seed, TerrainGeneratorType generatorType,
                                         TerrainScalePreset scale, ClimateLayout layout, HeightCurveVersion curve) {
        return createClientView(config, seed, generatorType, scale, layout, curve, null);
    }

    /** A client render-view world of a server world created with the Standard shape {@code standard} (null = current). */
    public static World createClientView(WorldConfiguration config, long seed, TerrainGeneratorType generatorType,
                                         TerrainScalePreset scale, ClimateLayout layout, HeightCurveVersion curve,
                                         com.stonebreak.world.generation.StandardShapeVersion standard) {
        return createClientView(config, seed, generatorType, scale, layout, curve, standard, null);
    }

    /** A client render-view world of a server world created with the feature set {@code features} (null = current). */
    public static World createClientView(WorldConfiguration config, long seed, TerrainGeneratorType generatorType,
                                         TerrainScalePreset scale, ClimateLayout layout, HeightCurveVersion curve,
                                         com.stonebreak.world.generation.StandardShapeVersion standard,
                                         com.stonebreak.world.generation.WorldFeatureVersion features) {
        return new World(Mode.CLIENT, config, seed, generatorType, scale, layout, curve, features, standard, null, true);
    }

    /** A detached world (no stream, no store; cubes created by writes) for tests and tools. */
    public static World createDetached(WorldConfiguration config, long seed) {
        return new World(Mode.DETACHED, config, seed, TerrainGeneratorType.STANDARD, TerrainScalePreset.ONE_TO_FOUR,
            ClimateLayout.DEFAULT, null, null, null, null, false);
    }

    private World(Mode mode, WorldConfiguration config, long seed, TerrainGeneratorType generatorType,
                  TerrainScalePreset scale, ClimateLayout layout, HeightCurveVersion curve,
                  com.stonebreak.world.generation.WorldFeatureVersion features,
                  com.stonebreak.world.generation.StandardShapeVersion standard, Path worldDir, boolean buildMeshes) {
        this.mode = mode;
        this.config = config;
        this.seed = seed;
        this.generatorType = generatorType == null ? TerrainGeneratorType.STANDARD : generatorType;
        this.terrainScale = scale == null ? TerrainScalePreset.ONE_TO_FOUR : scale;
        this.climateLayout = ClimateLayout.orDefault(layout);
        this.heightCurve = HeightCurveVersion.orCurrent(curve);
        this.worldFeatures = com.stonebreak.world.generation.WorldFeatureVersion.orCurrent(features);
        this.standardShape = com.stonebreak.world.generation.StandardShapeVersion.orCurrent(standard);

        if (mode != Mode.DETACHED) {
            applyUserSettings(config);
        }

        this.storeDir = worldDir != null ? worldDir.resolve("cubes") : null;
        if (storeDir != null) {
            try {
                blockStates.load(storeDir.resolve(BLOCK_STATES_FILE));
            } catch (RuntimeException e) {
                LOGGER.error("Block-state table of {} unreadable; starting fresh", storeDir, e);
            }
        }

        CubeWorld v;
        CubeStream s = null;
        CubeStore st = null;
        NativeTerrain t = null;
        long minY = WorldConfiguration.MIN_Y;
        long maxY = WorldConfiguration.MAX_Y;
        int air = BlockType.AIR.getId();
        int meshFlags = buildMeshes ? CubeStream.MESH_SMOOTH_LIGHTING | CubeStream.MESH_GREEDY : CubeStream.NO_MESH;
        switch (mode) {
            case SERVER -> {
                t = NativeTerrain.create(seed, this.generatorType, this.terrainScale, this.climateLayout,
                    this.heightCurve, this.worldFeatures, this.standardShape, blockStates);
                v = CubeWorld.createForGenerator(minY, maxY, air, t.cvGenerator());
                StonebreakBlockTable.apply(v);
                st = storeDir != null ? CubeStore.open(storeDir) : null;
                s = CubeStream.create(v, st, t.cvGenerator(), config.getChunkBuildThreads(), meshFlags);
            }
            case CLIENT -> {
                v = CubeWorld.create(minY, maxY, air, null);
                StonebreakBlockTable.apply(v);
                s = CubeStream.createRemote(v, Math.max(1, config.getChunkBuildThreads()), meshFlags);
                CubeRenderAssets.attach(v, blockStates);
            }
            default -> {
                // No generator: never-generated space is empty, so its surface and top sit on the floor and
                // every missing cube above it is KNOWN AIR (a detached world reads as an empty world).
                v = CubeWorld.create(minY, maxY, air, (cx, cz, sky, top) -> {
                    java.util.Arrays.fill(sky, minY);
                    java.util.Arrays.fill(top, minY);
                    return true;
                });
                StonebreakBlockTable.apply(v);
            }
        }
        if (s != null && buildMeshes) {
            // Relief blocks (ore nuggets, BlockFlags.DETAIL) draw their model only near the camera.
            s.setDetailRadius(DETAIL_RADIUS);
        }
        this.voxels = v;
        this.stream = s;
        this.store = st;
        this.terrain = t;
        this.world = WorldHost.open(this, v.pointer(), blockStates.handle(), switch (mode) {
            case SERVER -> WorldAbi.SBG_WORLD_SERVER;
            case CLIENT -> WorldAbi.SBG_WORLD_CLIENT;
            case DETACHED -> WorldAbi.SBG_WORLD_DETACHED;
        }, minY, maxY, random.seed());
        random.alsoRestart(() -> WorldAbi.sbg_world_chance_restart(world));

        this.snowLayerManager = new SnowLayerManager(this);
        com.stonebreak.crafting.SmeltingManager smelting = null;
        try {
            Game g = Game.getInstance();
            if (g != null) {
                smelting = g.getSmeltingManager();
            }
        } catch (Exception ignored) {
            // very early bootstrap / tests
        }
        this.containers = new com.stonebreak.blocks.container.Containers(this, smelting);
        this.containers.attach();
        // Eager: it must be the fires' anchor before the first cube carrying a camp installs.
        this.goblinCamps = new com.stonebreak.mobs.goblin.camp.CampRegistry(this);
        // Eager too: it listens for the cubes that carry its nests.
        this.vultureNests = new com.stonebreak.mobs.vulture.nest.VultureNestRegistry(this);
        this.cactusContact = new com.stonebreak.blocks.cactus.CactusContactSystem(this);
        this.spikeContact = new com.stonebreak.blocks.palisade.SpikeContactSystem(this);
        LOGGER.info("World created: mode={} seed={} generator={} scale={} climate={} store={}", mode, seed,
            this.generatorType, this.terrainScale, this.climateLayout, storeDir);
    }

    private static void applyUserSettings(WorldConfiguration config) {
        try {
            com.stonebreak.config.Settings s = com.stonebreak.config.Settings.getInstance();
            config.setRenderDistance(s.getRenderDistance());
            config.setVerticalRenderDistance(s.getVerticalRenderDistance());
            config.setLodRange(s.getLodDistance());
            config.setLodEnabled(s.getLodEnabled());
            config.setLodQuality(com.stonebreak.world.fastlod.FastLodQuality.parse(s.getLodQuality()));
        } catch (Exception ignored) {
            // Settings singleton unavailable (e.g. very early bootstrap) - config defaults.
        }
    }

    static int i(long v) {
        return Math.toIntExact(v);
    }

    /**
     * True when a block position fits the int-coordinate subsystems that are not ported to 64-bit yet
     * (animated blocks, torch support, replication sinks, MultiplayerSession - 3B/Phase 4). Edits beyond
     * +-2^31 skip their notifications instead of throwing.
     */
    static boolean fitsInt(long x, long y, long z) {
        return x == (int) x && y == (int) y && z == (int) z;
    }

    // ===== accessors =============================================================================================

    /** Everything that is left to chance in this world. Ask through {@link WorldRandom#of}, which also takes stubs. */
    public WorldRandom random() {
        return random;
    }

    public Mode mode() {
        return mode;
    }

    /** The {@code sbg_world*}; it lives as long as this. Once {@link #cleanup} ran it reads as an empty world that takes no writes. */
    public MemorySegment handle() {
        return world;
    }

    /** The native voxel world (blocks, layers, blobs, surface tracker, encode/decode). */
    public CubeWorld voxels() {
        return voxels;
    }

    /** The native stream, or null for a detached world. */
    public CubeStream stream() {
        return stream;
    }

    /** The cube store, or null when the world is not persisted. */
    public CubeStore cubeStore() {
        return store;
    }

    /** Directory of the cube store (and the block-state table), or null. */
    public Path cubeStoreDir() {
        return storeDir;
    }

    /** This world's block-state names &lt;-&gt; STATE layer ids. */
    public BlockStateRegistry blockStates() {
        return blockStates;
    }

    public TerrainScalePreset getTerrainScale() {
        return terrainScale;
    }

    /**
     * The world's climate layout: fixed at creation, part of its identity like the seed (DIFFUSION worlds build
     * their terrain from it; Standard worlds carry it and ignore it).
     */
    public ClimateLayout getClimateLayout() {
        return climateLayout;
    }

    /**
     * The world's height-curve version: fixed at creation, part of its identity (DIFFUSION worlds build their terrain
     * with it - saved worlds keep theirs, so new cubes never meet old ones at a seam; Standard worlds ignore it).
     */
    public HeightCurveVersion getHeightCurve() {
        return heightCurve;
    }

    /** The world's feature set (boulders, ...): fixed at creation, part of its identity (DIFFUSION worlds only). */
    public com.stonebreak.world.generation.WorldFeatureVersion getWorldFeatures() {
        return worldFeatures;
    }

    /** The world's Standard shape (STANDARD worlds' terrain; DIFFUSION worlds carry it and ignore it). */
    public com.stonebreak.world.generation.StandardShapeVersion getStandardShape() {
        return standardShape;
    }

    public void setStreamBudget(StreamBudget budget) {
        this.budget = budget == null ? DEFAULT_BUDGET : budget;
    }

    /**
     * True when this is a client render-view world ({@link #createClientView}): generates no terrain, runs no
     * authoritative sim.
     */
    public boolean isRenderOnly() {
        return mode == Mode.CLIENT;
    }

    /**
     * True for a scene (the battle arena, the firing range): a world this client both simulates and draws, with no
     * server and no client shadows, so its entities play their own visuals ({@code Entity.updateSceneVisuals}).
     */
    public boolean isScene() {
        return false;
    }

    /** True for the authoritative world (server mode or a detached test world): sims run here. */
    public boolean isAuthoritative() {
        return mode != Mode.CLIENT;
    }

    // ===== Phase 3 events ========================================================================================

    public void addInstallListener(CubeEvents.InstallListener l) { installListeners.add(l); }
    public void removeInstallListener(CubeEvents.InstallListener l) { installListeners.remove(l); }
    public void addUnloadPendingHook(CubeEvents.UnloadPendingHook h) { unloadPendingHooks.add(h); }
    public void removeUnloadPendingHook(CubeEvents.UnloadPendingHook h) { unloadPendingHooks.remove(h); }
    public void addSaveHook(CubeEvents.SaveHook h) { saveHooks.add(h); }
    public void removeSaveHook(CubeEvents.SaveHook h) { saveHooks.remove(h); }
    public void addUnloadListener(CubeEvents.UnloadListener l) { unloadListeners.add(l); }
    public void removeUnloadListener(CubeEvents.UnloadListener l) { unloadListeners.remove(l); }
    public void addMeshConsumer(CubeEvents.MeshConsumer c) { meshConsumers.add(c); }
    public void removeMeshConsumer(CubeEvents.MeshConsumer c) { meshConsumers.remove(c); }
    public void addChangeListener(CubeEvents.ChangeListener l) { changeListeners.add(l); }
    public void removeChangeListener(CubeEvents.ChangeListener l) { changeListeners.remove(l); }
    public void addColumnReadinessListener(CubeEvents.ColumnReadinessListener l) { readinessListeners.add(l); }
    public void removeColumnReadinessListener(CubeEvents.ColumnReadinessListener l) { readinessListeners.remove(l); }

    // ===== streaming ============================================================================================

    /**
     * Replaces the stream's viewers (any thread). Server: one per player (3B-N wires ServerLevel); client: the
     * world sets its own from the local player in {@link #updateMainThread()}.
     */
    public void setStreamCenters(List<StreamCenter> centers) {
        if (stream != null && !cleanedUp && !streamHeld) {
            streamCenters = List.copyOf(centers);
            stream.setCenters(centers);
        }
    }

    /**
     * OWNER THREAD. Keeps the land as it is loaded now, for good: nothing comes, nothing goes, wherever the viewers move.
     * Every system meets the loaded cubes once more, in the order of their positions. For recordings, whose world must not
     * depend on how fast, or in which order, land loads.
     */
    public void holdStream() {
        streamHeld = true;
        random.restart();
        WorldHost.check(WorldAbi.sbg_world_settle(world));
    }

    /** The stream's current viewers (as last set; empty before the first {@link #setStreamCenters}). */
    public List<StreamCenter> streamCenters() {
        return streamCenters;
    }

    /** A viewer at a block position with this world's radii (render distance, vertical render distance). */
    public StreamCenter centerAt(long x, long y, long z) {
        return new StreamCenter(x, y, z, config.getHorizontalRenderRadiusBlocks(),
            config.getVerticalRenderDistance(), BAND_BELOW, BAND_ABOVE);
    }

    /**
     * OWNER THREAD. One stream tick within {@link #setStreamBudget the budget}: installs finished cubes, unloads,
     * hands out meshes, and dispatches every event (see {@link CubeEvents}). No-op for a detached world.
     */
    public void tickStream() {
        owner.lock();
        try {
            CubeStream s = stream;
            if (s == null || cleanedUp || streamHeld) {
                return;
            }
            StreamBudget b = budget;
            streaming = true;
            try {
                WorldHost.check(WorldAbi.sbg_world_stream(world, s.pointer(), b.maxInstalls(), b.maxMeshes(), b.maxMeshBytes(), b.maxUnloads()));
            } finally {
                streaming = false;
            }
        } finally {
            owner.unlock();
        }
    }

    /** From the native world: something happened to a cube ({@code SBG_CUBE_*}). */
    void onCube(int what, CubePos pos) {
        if (!streaming) {
            cubeEvent(what, pos);
            return;
        }
        try {
            cubeEvent(what, pos);
        } catch (RuntimeException e) {
            LOGGER.error("Stream event {} at ({}, {}, {}) failed", what, pos.x(), pos.y(), pos.z(), e);
        }
    }

    private void cubeEvent(int what, CubePos pos) {
        switch (what) {
            case WorldAbi.SBG_COLUMN_READY -> {
                readyColumns.add(pos);
                for (CubeEvents.ColumnReadinessListener l : readinessListeners) l.onColumnReady(this, pos.x(), pos.z());
                return;
            }
            case WorldAbi.SBG_COLUMN_UNREADY -> {
                readyColumns.remove(pos);
                for (CubeEvents.ColumnReadinessListener l : readinessListeners) l.onColumnUnready(this, pos.x(), pos.z());
                return;
            }
            case WorldAbi.SBG_CUBE_PREDICTED -> {
                java.util.function.Consumer<CubePos> listener = localCubeListener;
                if (listener != null) listener.accept(pos);
                return;
            }
            default -> { }
        }
        if (what == WorldAbi.SBG_CUBE_GONE) {
            Cube cube = cubes.remove(pos);
            onUnloaded(cube != null ? cube : new Cube(this, pos));
            return;
        }
        if (what == WorldAbi.SBG_CUBE_INSTALLED) {
            cubes.remove(pos); // another thread may have asked for the one that left while it was leaving
        }
        Cube cube = getCube(pos.x(), pos.y(), pos.z());
        if (cube == null) {
            return;
        }
        switch (what) {
            case WorldAbi.SBG_CUBE_INSTALLED -> onInstalled(cube);
            case WorldAbi.SBG_CUBE_LEAVING -> onLeaving(cube);
            case WorldAbi.SBG_CUBE_PENDING -> {
                runSaveHooks(cube);
                for (CubeEvents.UnloadPendingHook h : unloadPendingHooks) h.onCubeUnloadPending(this, cube);
            }
            case WorldAbi.SBG_CUBE_STAYS -> onUnloadCancelled(cube);
            case WorldAbi.SBG_CUBE_CHANGED -> {
                for (CubeEvents.ChangeListener l : changeListeners) l.onCubeChanged(this, cube);
            }
            case WorldAbi.SBG_CUBE_SAVING -> runSaveHooks(cube);
            default -> { }
        }
    }

    /** From the native world: a mesh is handed out. Display only; what changed comes as SBG_CUBE_CHANGED. */
    void onMesh(int slot) {
        if (meshConsumers.isEmpty()) {
            return;
        }
        try {
            StreamMesh mesh = stream.mesh(slot);
            for (CubeEvents.MeshConsumer c : meshConsumers) {
                c.onCubeMesh(this, mesh);
            }
        } catch (RuntimeException e) {
            LOGGER.error("A mesh of the stream could not be taken", e); // like any other event that fails
        }
    }

    /** From the native world: it did something by itself, or a facing or animation state was set ({@code SBG_HAPPENED_*}). */
    void onHappened(int what, long x, long y, long z, int value) {
        switch (what) {
            case WorldAbi.SBG_HAPPENED_BLOCK -> {
                ServerMutationSinks.BlockSink sink = serverSinks.blocks();
                if (sink != null) sink.onServerBlockChange(i(x), i(y), i(z), BlockIds.of(value));
            }
            case WorldAbi.SBG_HAPPENED_WATER -> {
                ServerMutationSinks.WaterSink sink = serverSinks.water();
                if (sink != null) sink.onServerWaterChange(i(x), i(y), i(z), value);
            }
            case WorldAbi.SBG_HAPPENED_SNOW -> {
                ServerMutationSinks.SnowSink sink = serverSinks.snow();
                if (sink != null) sink.onServerSnowChange(i(x), i(y), i(z), value);
            }
            case WorldAbi.SBG_HAPPENED_META -> {
                BlockMetaListener l = blockMetaListener;
                if (l != null) l.onBlockMetaChanged(x, y, z);
            }
            default -> { // the state of a bush, of wheat, of soil
                ServerMutationSinks.StateSink sink = serverSinks.states();
                if (sink != null) sink.onServerStateChange(i(x), i(y), i(z));
            }
        }
    }

    /** From the native world: a block came loose by itself. */
    void onBroken(double x, double y, double z, BlockType block, String state) {
        com.stonebreak.util.DropUtil.handleBlockBroken(this, new org.joml.Vector3d(x, y, z), block, state, null, 0, null);
    }

    private void onInstalled(Cube cube) {
        rememberedLights.onCubeInstalled(cube);
        animatedBlockRegistry.onCubeInstalled(cube);
        for (CubeEvents.InstallListener l : installListeners) {
            l.onCubeInstalled(this, cube);
        }
    }

    private void onLeaving(Cube cube) {
        // While the cube's torches are known: they keep lighting the far terrain that takes its place.
        rememberedLights.onCubeUnloadPending(this, cube);
    }

    /**
     * The cube was to go but was wanted again before it went. Undoes what was given up: remembered lights go back to the live blocks, frozen camps
     * wake from the fire state just written, and the hooks restore what they removed (entities come back from the section just written).
     */
    private void onUnloadCancelled(Cube cube) {
        rememberedLights.onCubeInstalled(cube);
        for (CubeEvents.UnloadPendingHook h : unloadPendingHooks) {
            h.onCubeUnloadCancelled(this, cube);
        }
    }

    private void onUnloaded(Cube cube) {
        animatedBlockRegistry.onCubeUnloaded(cube);
        for (CubeEvents.UnloadListener l : unloadListeners) {
            l.onCubeUnloaded(this, cube);
        }
    }

    /**
     * OWNER THREAD. Saves everything now: {@link #flushCubeBlobs()} then {@link #commitCubes()} (blocking I/O).
     * No-op without a store. Savers that must not block the owner thread split the two (3B-S SaveService).
     */
    public void saveAll() {
        if (stream == null || store == null || cleanedUp) {
            return;
        }
        flushCubeBlobs();
        commitCubes();
    }

    /**
     * OWNER THREAD (server tick thread / the thread running {@link #tickStream()}). Puts the game state of every
     * loaded cube into its blob: container registries, then the {@link CubeEvents.SaveHook}s (entities,
     * saplings), then writes the blob of each cube whose payload changed. Cheap (no I/O). No-op without a store.
     */
    public void flushCubeBlobs() {
        if (stream == null || store == null || cleanedUp) {
            return;
        }
        if (!becomeOwner()) {
            LOGGER.error("The world is still ticking: what the game keeps with its cubes is not saved this time");
            return;
        }
        try {
            WorldHost.check(WorldAbi.sbg_world_flush(world, 0));
        } finally {
            owner.unlock();
        }
    }

    /** Waits for the thread that ticks, but not for ever. */
    private boolean becomeOwner() {
        boolean interrupted = false;
        long until = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(PATIENCE_SECONDS);
        try {
            while (true) {
                try {
                    return owner.tryLock(Math.max(0, until - System.nanoTime()), java.util.concurrent.TimeUnit.NANOSECONDS);
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    /**
     * Any thread (blocking I/O). Makes everything written so far durable: the block-state table first (cube
     * records reference its ids), then {@code cv_stream_save_all} = every changed cube + column record and
     * {@code cv_store_flush}. Concurrent calls are serialized. No-op without a store or after {@link #cleanup}.
     */
    public void commitCubes() {
        if (stream == null || store == null) {
            return;
        }
        synchronized (commitLock) {
            if (cleanedUp) {
                return;
            }
            saveBlockStates();
            vultureNests.saveLedger();
            stream.saveAll();
            // The owner thread may have registered a state id (and written it into a cube the save just
            // encoded) while the store saved: write the table again when it grew.
            saveBlockStates();
        }
    }

    private void runSaveHooks(Cube cube) {
        if (!isAuthoritative()) {
            return;
        }
        for (CubeEvents.SaveHook h : saveHooks) {
            try {
                h.onCubeSave(this, cube);
            } catch (RuntimeException e) {
                LOGGER.error("Save hook failed for cube {}", cube.pos(), e);
            }
        }
    }

    private void saveBlockStates() {
        if (storeDir == null) {
            return;
        }
        try {
            blockStates.save(storeDir.resolve(BLOCK_STATES_FILE));
        } catch (RuntimeException e) {
            LOGGER.error("Could not save the block-state table to {}", storeDir, e);
        }
    }

    /** True when every band cube of column cube (cx, cz) is installed and meshed (CV_EV_COLUMN_READY). */
    public boolean isColumnReady(long cx, long cz) {
        if (cleanedUp) {
            return false;
        }
        // A detached world has no stream: every column counts as ready (tests, tools).
        return mode == Mode.DETACHED || readyColumns.contains(new CubePos(cx, 0, cz));
    }

    /** The column readiness of the column holding block (x, z). */
    public boolean isColumnReadyAt(long x, long z) {
        return isColumnReady(x >> 5, z >> 5);
    }

    /** Native stream counters (debug overlay); null for a detached world. */
    public StreamStats streamStats() {
        return stream != null && !cleanedUp ? stream.stats() : null;
    }

    // ===== update entry points ==================================================================================

    /** Legacy rendered update: the sim of an authoritative world. A render-only one has none. */
    public void update(com.stonebreak.rendering.Renderer renderer) {
        if (!isRenderOnly()) {
            updateSimulation(Game.getDeltaTime());
        }
    }

    /**
     * Authoritative simulation step (server tick thread): stream tick (installs, unloads, events), then water,
     * leaf decay, saplings, cactus contact and furnaces.
     */
    public void updateSimulation(float deltaTime) {
        owner.lock();
        try {
            tickStream();
            WorldHost.check(WorldAbi.sbg_world_tick(world, deltaTime));
            cactusContact.tick(deltaTime);
            spikeContact.tick(deltaTime);
            containers.tick(deltaTime);
            goblinCamps.tick(deltaTime);
            vultureNests.tick(deltaTime);
        } finally {
            owner.unlock();
        }
    }

    /**
     * OWNER THREAD (or inline at shutdown), before the final save: every goblin camp freezes into its fire as it
     * would at a cube unload — its members leave the entity manager and the camp is written into the fire's state —
     * so the closing save carries each camp once (as camp data, not also as loose goblins). Authoritative only.
     */
    public void freezeCampsForClose() {
        owner.lock();
        try {
            if (!isAuthoritative()) {
                return;
            }
            containers.freezeCamps();
        } finally {
            owner.unlock();
        }
    }

    /**
     * The streaming half of {@link #updateSimulation} alone: installs, unloads and population run, but
     * nothing simulates — no water, growth, furnaces. The main menu's preview of a saved world ticks only this.
     */
    public void updateStreaming() {
        tickStream();
    }

    /**
     * Main (GL) thread, every frame: on a client world, follows the local player with the stream's viewer and
     * ticks the stream (REMESHED meshes must reach GL on this thread).
     */
    public void updateMainThread() {
        if (!isRenderOnly() || stream == null || cleanedUp) {
            return;
        }
        var player = Game.getPlayer();
        if (player != null) {
            org.joml.Vector3dc p = player.getPosition();
            StreamCenter c = centerAt((long) Math.floor(p.x()), (long) Math.floor(p.y()), (long) Math.floor(p.z()));
            StreamCenter last = lastClientCenter;
            if (last == null || !last.equals(c)) {
                lastClientCenter = c;
                setStreamCenters(List.of(c));
            }
        }
        tickStream();
    }

    /** Kept for the game loop; GPU cleanup of cube meshes belongs to the renderer now (3B-R). */
    public void processGpuCleanupQueue() {
    }

    // ===== cubes ================================================================================================

    /** The loaded cube (cx, cy, cz), or null. */
    public Cube getCube(long cx, long cy, long cz) {
        CubePos pos = new CubePos(cx, cy, cz);
        Cube known = cubes.get(pos);
        if (known != null || cleanedUp) {
            return known;
        }
        MemorySegment cube = WorldAbi.sbg_world_cube(world, cx, cy, cz);
        if (cube.address() == 0) {
            return null;
        }
        Cube made = new Cube(this, pos, cube);
        Cube other = cubes.putIfAbsent(pos, made);
        return other != null ? other : made;
    }

    /** The loaded cube holding block (x, y, z), or null. */
    public Cube getCubeAt(long x, long y, long z) {
        return getCube(x >> 5, y >> 5, z >> 5);
    }

    /** True when cube (cx, cy, cz) is loaded. */
    public boolean hasCube(long cx, long cy, long cz) {
        return !cleanedUp && voxels.hasCube(cx, cy, cz);
    }

    /** Every loaded cube as of now: bottom up, then along z, then along x. */
    public Collection<Cube> getLoadedCubes() {
        if (cleanedUp) {
            return List.of();
        }
        List<Cube> out = new ArrayList<>();
        try (Arena arena = Arena.ofConfined()) {
            long room = WorldAbi.sbg_world_cubes(world, MemorySegment.NULL, 0) + 64;
            MemorySegment all = arena.allocate(ValueLayout.JAVA_LONG, room * 3);
            long n = Math.min(room, WorldAbi.sbg_world_cubes(world, all, room));
            for (long k = 0; k < n; k++) {
                Cube cube = getCube(all.getAtIndex(ValueLayout.JAVA_LONG, k * 3), all.getAtIndex(ValueLayout.JAVA_LONG, k * 3 + 1),
                    all.getAtIndex(ValueLayout.JAVA_LONG, k * 3 + 2));
                if (cube != null) out.add(cube);
            }
        }
        return Collections.unmodifiableList(out);
    }

    public int getLoadedCubeCount() {
        return cleanedUp ? 0 : (int) voxels.cubeCount();
    }

    /** Debug alias of {@link #getLoadedCubeCount()} (overlay rows; counts CUBES now). */
    public int getLoadedChunkCount() {
        return getLoadedCubeCount();
    }

    /**
     * Ensures cube (cx, cy, cz) exists, creating it filled with air when absent and either the world is
     * DETACHED (tests, tools, the battle arena) or the whole cube is KNOWN AIR ({@link #isCubeKnownAir}) - the
     * stream never loads all-air cubes, so building above the terrain needs the cube made first. On a SERVER
     * world the stream adopts the created cube (INSTALLED next tick, saved like any edit, the raised column top
     * pulls it into clients' bands); on a CLIENT world it is a local prediction the server's record replaces
     * ({@link #setLocalCubeListener} asks the server for it). A cube with unknown cells is never created (that
     * would wipe terrain still loading): null until the stream brings it.
     */
    public Cube ensureCube(long cx, long cy, long cz) {
        if (cleanedUp) {
            return null;
        }
        WorldHost.check(WorldAbi.sbg_world_need_cube(world, cx, cy, cz));
        return getCube(cx, cy, cz);
    }

    /**
     * True when cube (cx, cy, cz) is missing and every cell of it is known air: its column is known and the cube
     * lies wholly at or above the highest TOP of the column's 32x32 footprint.
     */
    public boolean isCubeKnownAir(long cx, long cy, long cz) {
        if (cleanedUp || voxels.hasCube(cx, cy, cz)) {
            return false;
        }
        CubeWorld.TopRange r = voxels.topRange(cx, cz);
        return r.known() && (cy << 5) >= r.topMax();
    }

    /**
     * CLIENT worlds: told (owner thread) when {@link #ensureCube} created a predicted air cube, so the network
     * layer can request the server's real record for it (a cube the client holds is never "missing").
     */
    public void setLocalCubeListener(java.util.function.Consumer<CubePos> listener) {
        this.localCubeListener = listener;
    }

    /** True when block (x, y, z)'s cube is loaded (a missing cube is false even in known air). */
    public boolean isLoaded(long x, long y, long z) {
        if (cleanedUp || !WorldConfiguration.inBounds(y)) {
            return false;
        }
        return voxels.hasCube(x >> 5, y >> 5, z >> 5);
    }

    /** True when block (x, y, z) lies in the world and its cube is not loaded. */
    public boolean isUnloaded(long x, long y, long z) {
        return !cleanedUp && WorldConfiguration.inBounds(y) && !voxels.hasCube(x >> 5, y >> 5, z >> 5);
    }

    /**
     * {@link #getBlockAt} for places a client names, which may be anywhere: the same answer, without the land's generator.
     * Where nothing is loaded {@code getBlockAt} makes the land to say that it is air, on the thread that asks; some packets
     * could stop a server with that (#482). C++: {@code World::block_there}.
     */
    public static BlockType blockThere(World world, long x, long y, long z) {
        return world.isUnloaded(x, y, z) ? BlockType.AIR : world.getBlockAt(x, y, z);
    }

    /** True when the cell's content is known: its cube is loaded, it is known air, or it is out of bounds. */
    public boolean isKnown(long x, long y, long z) {
        return !cleanedUp && voxels.get(x, y, z) != CubeWorld.MISSING;
    }

    /**
     * True when a body at block (x, y, z) can be simulated: its cell and the one under it are known (loaded or
     * known air). Replaces the column-era {@code isChunkRenderableAt}: the player is held until the ground
     * under it has streamed in.
     */
    public boolean isAreaReadyAt(long x, long y, long z) {
        return isKnown(x, y, z) && isKnown(x, y - 1, z);
    }

    /**
     * The fraction (0..1) of 16-block columns within {@code radius} (a disc, in 16-block units, the menu
     * showcase's convention) whose cube column is READY ({@link #isColumnReady}).
     */
    public float areaDrawnFraction(int centerChunkX, int centerChunkZ, int radius) {
        int total = 0;
        int drawn = 0;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz > radius * radius) {
                    continue;
                }
                total++;
                long x = (long) (centerChunkX + dx) * 16;
                long z = (long) (centerChunkZ + dz) * 16;
                if (isColumnReadyAt(x, z)) {
                    drawn++;
                }
            }
        }
        return total == 0 ? 1f : (float) drawn / total;
    }

    // ===== surface ==============================================================================================

    /** First free y above the topmost sky-opaque block at (x, z) (generator answer where never generated). */
    public long surfaceY(long x, long z) {
        return cleanedUp ? WorldConfiguration.MIN_Y : voxels.surfaceY(x, z);
    }

    /** First free y above the topmost non-air block at (x, z), water included. */
    public long topY(long x, long z) {
        return cleanedUp ? WorldConfiguration.MIN_Y : voxels.topY(x, z);
    }

    // ===== physics (engine cp_*) ================================================================================

    private volatile com.stonebreak.world.physics.WorldPhysics physics;

    /** This world's physics, created on first use by the thread that simulates this world. */
    public com.stonebreak.world.physics.WorldPhysics physics() {
        com.stonebreak.world.physics.WorldPhysics p = physics;
        if (p == null) {
            synchronized (this) {
                p = physics;
                if (p == null) {
                    if (cleanedUp) {
                        // Closed: no physics of its own (WorldPhysics.of answers over the closed-world
                        // accessors - all air - instead of throwing at a straggling caller).
                        return null;
                    }
                    p = com.stonebreak.world.physics.WorldPhysics.create(this);
                    WorldAbi.sbg_world_set_physics(world, p.engine().nativeHandle());
                    physics = p;
                }
            }
        }
        return p;
    }

    /** A block or block state changed (no-op before physics exists). */
    public void invalidatePhysicsBlock(long x, long y, long z) {
        WorldAbi.sbg_world_touched(world, WorldAbi.SBG_TOUCHED_BLOCK, x, y, z);
    }

    /** A water level changed. */
    public void invalidatePhysicsWater(long x, long y, long z) {
        WorldAbi.sbg_world_touched(world, WorldAbi.SBG_TOUCHED_WATER, x, y, z);
    }

    /** A cell's own shape changed (a snow layer). */
    public void invalidatePhysicsCell(long x, long y, long z) {
        WorldAbi.sbg_world_touched(world, WorldAbi.SBG_TOUCHED_CELL, x, y, z);
    }

    /** A cube arrived (INSTALLED), changed (CV_EV_CHANGED: population, decodes), was created or left. */
    public void invalidatePhysicsCube(long cx, long cy, long cz) {
        WorldAbi.sbg_world_touched(world, WorldAbi.SBG_TOUCHED_CUBE, cx, cy, cz);
    }

    /** Additional static model colliders queried by player physics. Ordinary voxel worlds have none. */
    public List<float[]> getStaticCollisionBoxes(Vector3f position, float range) {
        return List.of();
    }

    // ===== blocks ===============================================================================================

    /** The block at (x, y, z): AIR out of bounds, in known air, and for unknown (unloaded) cells. */
    public BlockType getBlockAt(long x, long y, long z) {
        if (cleanedUp) {
            return BlockType.AIR;
        }
        int id = voxels.get(x, y, z);
        return id <= 0 ? BlockType.AIR : BlockIds.of(id);
    }

    /** The raw block id, AIR's id in known air / out of bounds, {@link CubeWorld#MISSING} when unknown. */
    public int getBlockIdAt(long x, long y, long z) {
        return cleanedUp ? CubeWorld.MISSING : voxels.get(x, y, z);
    }

    public boolean setBlockAt(long x, long y, long z, BlockType blockType) {
        return setBlockAt(x, y, z, blockType, false);
    }

    public boolean setBlockAt(long x, long y, long z, BlockType blockType, boolean isPlayerModification) {
        return setBlockAt(x, y, z, blockType, isPlayerModification, null);
    }

    /**
     * Writes a block (the one block-change funnel: physics, water/leaf/sapling sims, animated blocks, torch
     * support, replication of player edits). On a type change the cell's state, water and snow layers are
     * cleared (a WATER cell keeps its water value, a SNOW cell its count). The placement state is written
     * after the block and rides along in the player's block-change intent.
     *
     * @return false when out of bounds or the cube is not loaded (DETACHED worlds create it)
     */
    public boolean setBlockAt(long x, long y, long z, BlockType blockType, boolean isPlayerModification,
                              String placementState) {
        if (blockType == null || cleanedUp) {
            return false;
        }
        try (Scratch s = Scratch.open()) {
            MemorySegment before = s.ints(0);
            int set = WorldHost.check(WorldAbi.sbg_world_set(world, x, y, z, blockType.getId(), isPlayerModification ? 1 : 0, s.of(placementState), before));
            if (set == WorldAbi.SBG_SET_CHANGED && isPlayerModification && fitsInt(x, y, z)) {
                com.stonebreak.network.MultiplayerSession.onLocalBlockChange(
                        i(x), i(y), i(z), blockType, BlockIds.of(before.get(ValueLayout.JAVA_INT, 0)), placementState);
            }
            return set != WorldAbi.SBG_SET_FAILED;
        }
    }

    /**
     * Writes a block WITHOUT the funnel (no sims, no torch sweep, no replication; layers still cleared) - for
     * bulk placement by game code that runs its own bookkeeping (tree growth, structure stamps). Physics is
     * still invalidated. False when the cube is not loaded.
     */
    public boolean setBlockRaw(long x, long y, long z, BlockType blockType) {
        return !cleanedUp && WorldHost.check(WorldAbi.sbg_world_set_raw(world, x, y, z, blockType.getId())) != 0;
    }

    /** True when the cell at the position is full of water ({@link BlockType#holdsWater()}). */
    public boolean isPositionUnderwater(long x, long y, long z) {
        return getBlockAt(x, y, z).holdsWater();
    }

    // ===== block states (STATE layer + cube payload) ===========================================================

    /**
     * The block state string at a position, or null (no state, unloaded). Payload-carrying states (furnace,
     * crafting table) come back whole from the cube's payload; others from the STATE layer id.
     */
    public String getBlockStateAt(long x, long y, long z) {
        // Block code sees its own state only: the block-meta segment (facing, anim) is the world's.
        return com.stonebreak.blocks.BlockMeta.payload(getRawBlockStateAt(x, y, z));
    }

    /**
     * The whole state string at a position, block meta included ({@link com.stonebreak.blocks.BlockMeta}): what
     * state echoes, cube streams and saves carry. Block systems read {@link #getBlockStateAt}.
     */
    public String getRawBlockStateAt(long x, long y, long z) {
        if (cleanedUp) {
            return null;
        }
        int id = WorldAbi.sbg_world_state_number(world, x, y, z);
        if (id != WorldAbi.SBG_STATE_TEXT) {
            return blockStates.nameOf(id);
        }
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> WorldAbi.sbg_world_state(world, x, y, z, out, cap));
        }
    }

    /**
     * Sets the block state string (null/blank clears). The STATE layer gets the state's mesh-variant id (a
     * change remeshes the cube natively); payload beyond the variant key is kept in the cube. No-op when the
     * cube is not loaded.
     */
    public void setBlockStateAt(long x, long y, long z, String state) {
        if (cleanedUp) {
            return;
        }
        // A block's own state keeps the cell's facing and animation state; one that carries its own meta is all of it and replaces both.
        try (Scratch s = Scratch.open()) {
            WorldHost.check(WorldAbi.sbg_world_state_set(world, x, y, z, s.of(state)));
        }
    }

    /** Writes the whole state string, block meta included, exactly as given (null/blank clears). */
    public void setRawBlockStateAt(long x, long y, long z, String state) {
        if (cleanedUp) {
            return;
        }
        try (Scratch s = Scratch.open()) {
            WorldHost.check(WorldAbi.sbg_world_state_set_raw(world, x, y, z, s.of(state)));
        }
    }

    // ===== block meta: facing + animation state (BlockMeta) ======================================================

    /** Hears every block-meta change (facing, anim) on this world; the integrated server replicates them. */
    @FunctionalInterface
    public interface BlockMetaListener {
        void onBlockMetaChanged(long x, long y, long z);
    }

    private volatile BlockMetaListener blockMetaListener;

    /** Installs the block-meta listener (the server's state echo); null removes it. */
    public void setBlockMetaListener(BlockMetaListener listener) {
        this.blockMetaListener = listener;
    }

    /** The cell's generic facing ({@link com.stonebreak.blocks.SboFacing}), or null for the authored SOUTH. */
    public com.openmason.engine.model.Facing getBlockFacing(long x, long y, long z) {
        return com.stonebreak.blocks.BlockMeta.facing(getRawBlockStateAt(x, y, z));
    }

    /** Sets the cell's generic facing (null = the authored SOUTH) and reports it to the block-meta listener. */
    public void setBlockFacing(long x, long y, long z, com.openmason.engine.model.Facing facing) {
        WorldHost.check(WorldAbi.sbg_world_facing_set(world, x, y, z, facing == null ? com.stonebreak.abi.GameAbi.SBG_NONE : facing.quarterTurns()));
    }

    /** The animation state the server set at this cell (an SBO state name), or null. */
    public String getBlockAnimState(long x, long y, long z) {
        return com.stonebreak.blocks.BlockMeta.anim(getRawBlockStateAt(x, y, z));
    }

    /**
     * Sets the animation state of the block at this cell (an SBO state name; null clears it). On the server this
     * is THE way an animated block changes pose: the block-meta listener echoes it to every client, which plays
     * the state's clip. A no-op when the state is unchanged.
     *
     * @throws IllegalArgumentException for a name {@link com.stonebreak.blocks.BlockMeta#isValidAnim} refuses
     */
    public void setBlockAnimState(long x, long y, long z, String anim) {
        if (anim != null && !com.stonebreak.blocks.BlockMeta.isValidAnim(anim)) {
            throw new IllegalArgumentException("not an animation state: " + anim);
        }
        try (Scratch s = Scratch.open()) {
            WorldHost.check(WorldAbi.sbg_world_anim_set(world, x, y, z, s.of(anim)));
        }
    }

    // ===== water (WATER layer) ==================================================================================

    /**
     * The water value at a position in the game vocabulary ({@link ChunkWaterLayer}: 0 source, 1..7 flowing,
     * 8 falling, RIVER + octant), or -1 when the cell is not loaded water. A water plant's cell is a source.
     */
    public int getWaterValueAt(long x, long y, long z) {
        return cleanedUp ? -1 : WorldAbi.sbg_world_water(world, x, y, z);
    }

    /**
     * Writes a water value (game vocabulary; 0 = source) on a WATER cell; false when not loaded. Invalidates
     * physics (flow forces read the neighbours). The block itself is not changed.
     */
    public boolean setWaterValueAt(long x, long y, long z, int value) {
        return !cleanedUp && WorldHost.check(WorldAbi.sbg_world_water_set(world, x, y, z, value)) != 0;
    }

    /** Water level 0..8 (river = source) or -1 when not loaded water. */
    public int getWaterLevelAt(long x, long y, long z) {
        int value = getWaterValueAt(x, y, z);
        return value < 0 ? -1 : ChunkWaterLayer.level(value);
    }

    /** Flow octant of a river value from {@link #getWaterValueAt}, or -1. */
    public static int riverFlowOf(int waterValue) {
        return waterValue >= 0 && ChunkWaterLayer.isRiver(waterValue) ? ChunkWaterLayer.octant(waterValue) : -1;
    }

    /** True when the cell is a water source (a water plant's included). */
    public boolean isWaterSourceAt(long x, long y, long z) {
        return getWaterLevelAt(x, y, z) == ChunkWaterLayer.SOURCE;
    }

    /** Water cell state, or null when the position is not water. */
    public com.stonebreak.blocks.waterSystem.WaterBlock getWaterStateAt(long x, long y, long z) {
        int value = getWaterLevelAt(x, y, z);
        if (value < 0) {
            return null;
        }
        if (value == ChunkWaterLayer.FALLING) {
            return com.stonebreak.blocks.waterSystem.WaterBlock.falling(0);
        }
        return new com.stonebreak.blocks.waterSystem.WaterBlock(value, false);
    }

    /**
     * Generated water level at a column (sea, river, lake surface) from the generator, or
     * {@link WorldConfiguration#NO_WATER}; distinct from the live WATER layer.
     */
    public int getGeneratedWaterLevelAt(long x, long z) {
        if (cleanedUp) {
            return WorldConfiguration.NO_WATER;
        }
        return terrain().getWaterLevelAt(i(x), i(z));
    }

    // ===== snow (SNOW layer) ====================================================================================

    public SnowLayerManager getSnowLayerManager() {
        return snowLayerManager;
    }

    public int getSnowLayers(long x, long y, long z) {
        return snowLayerManager.getSnowLayers(x, y, z);
    }

    /** Visual/collision height of the block at a position (snow: its layer height). */
    public float getSnowHeight(long x, long y, long z) {
        BlockType block = getBlockAt(x, y, z);
        if (block == BlockType.SNOW) {
            return snowLayerManager.getSnowHeight(x, y, z);
        }
        return block.getVisualHeight();
    }

    // ===== remesh compat ========================================================================================

    /** No-op: block and meshed-layer writes mark cubes dirty natively and the stream re-meshes them. */
    public void triggerChunkRebuild(long worldX, long worldY, long worldZ) {
    }

    /** No-op: see {@link #triggerChunkRebuild}. */
    public void scheduleChunkRemeshAt(long x, long y, long z) {
    }

    /**
     * OWNER THREAD. Re-applies everything the mesher reads from the game (block table, fluid, face rules and, on a
     * display world, the unit-cube face textures - e.g. the leaf-transparency setting flips leaves between
     * cutout and opaque cubes) and re-meshes every installed cube ({@code CubeStream.remeshAll}: nearest first
     * through the normal budgets; meshes built from the old tables are dropped). The models stay (no setting
     * changes them).
     */
    public void rebuildAllLoadedChunks() {
        if (cleanedUp) {
            return;
        }
        if (isRenderOnly()) {
            CubeRenderAssets.reapply(voxels);
        } else {
            StonebreakBlockTable.apply(voxels);
        }
        CubeStream s = stream;
        if (s != null && !cleanedUp) {
            s.remeshAll();
        }
    }

    /**
     * Hot reload: block models, their boxes and (on a drawn world) their meshes are made again.
     *
     * @param layersMoved blocks sit in other layers of the block texture array: distant terrain starts over too
     */
    public void blockModelsReloaded(boolean layersMoved) {
        if (cleanedUp) {
            return;
        }
        animatedBlockRegistry.modelsReloaded();
        com.stonebreak.world.physics.WorldPhysics p = physics;
        if (p != null) p.blockShapesReloaded();
        if (isRenderOnly()) {
            rebuildAllLoadedChunks();
            if (layersMoved) attachOctreeLod(null); // the next frame creates it again
        }
    }

    /** Settings-menu signature (the position no longer matters). */
    public void rebuildAllLoadedChunks(int playerChunkX, int playerChunkZ) {
        rebuildAllLoadedChunks();
    }

    // ===== systems ==============================================================================================

    /** What waits for its turn or grows in one of the native systems ({@code SBG_SYSTEM_*}): cells of water, leaves about to fall, plants. */
    public int waiting(int system) {
        return WorldHost.check(WorldAbi.sbg_world_waiting(world, system));
    }

    /** The ticks a plant at a cell still needs ({@code SBG_SYSTEM_*}), or -1 when none grows there. */
    public int remainingTicks(int system, long x, long y, long z) {
        return WorldAbi.sbg_world_remaining(world, system, x, y, z); // -1 is no error here
    }

    /** Runs whole ticks of one native system ({@code SBG_SYSTEM_*}) alone: for tests. */
    public void advance(int system, int ticks) {
        WorldHost.check(WorldAbi.sbg_world_advance(world, system, ticks));
    }

    /** A cube goes and comes back with what was written down of it, as if the stream had said so: for tests and tools. */
    public void reloadCube(long cx, long cy, long cz) {
        WorldHost.check(WorldAbi.sbg_world_reload(world, cx, cy, cz));
    }

    /** Picks a ripe blueberry bush, which goes back to Mature and bears again; false when there is none. The berries are the caller's to make. */
    public boolean pickBush(long x, long y, long z) {
        return !cleanedUp && WorldHost.check(WorldAbi.sbg_world_pick_bush(world, x, y, z)) != 0;
    }

    /** Tills a cell of soil under open air; false when a hoe cannot. */
    public boolean till(long x, long y, long z) {
        return !cleanedUp && WorldHost.check(WorldAbi.sbg_world_till(world, x, y, z)) != 0;
    }

    /**
     * Torches about a cell that no longer holds them fall off. {@code gone}: it holds nothing although its block is solid (a door that swung open).
     *
     * @return where they were
     */
    public List<org.joml.Vector3i> dropTorches(long x, long y, long z, boolean gone) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(15 * 8);
            int n = WorldHost.check(WorldAbi.sbg_world_drop_torches(world, x, y, z, gone ? 1 : 0, out));
            List<org.joml.Vector3i> fell = new ArrayList<>(n);
            for (int k = 0; k < n; k++) {
                fell.add(new org.joml.Vector3i(i(out.getAtIndex(ValueLayout.JAVA_LONG, k * 3L)), i(out.getAtIndex(ValueLayout.JAVA_LONG, k * 3L + 1)),
                    i(out.getAtIndex(ValueLayout.JAVA_LONG, k * 3L + 2))));
            }
            return fell;
        }
    }

    

    public void setEntitySpawner(com.stonebreak.mobs.entities.EntitySpawner entitySpawner) {
        this.entitySpawner = entitySpawner;
    }

    public com.stonebreak.mobs.entities.EntitySpawner getEntitySpawner() {
        return entitySpawner;
    }

    public void setEntityManager(com.stonebreak.mobs.entities.EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** This world's entity manager if bound, else null (never substitute {@code Game.getEntityManager()}). */
    public com.stonebreak.mobs.entities.EntityManager getEntityManager() {
        return entityManager;
    }

    /** Whom this world's creatures know of; null for nobody. */
    public void setPlayerLocator(com.stonebreak.mobs.entities.ai.behavior.PlayerLocator playerLocator) {
        boolean nobody = playerLocator == null || playerLocator == com.stonebreak.mobs.entities.ai.behavior.PlayerLocator.NONE;
        this.playerLocator = nobody ? com.stonebreak.mobs.entities.ai.behavior.PlayerLocator.NONE : playerLocator;
        playerRoster = nobody ? null : com.stonebreak.mobs.entities.ai.behavior.PlayerRoster.of(playerLocator);
        com.stonebreak.mobs.entities.Place.of(this).watch(playerRoster);
    }

    public com.stonebreak.mobs.entities.ai.behavior.PlayerLocator getPlayerLocator() {
        return playerLocator;
    }

    public TerrainGeneratorType getGeneratorType() {
        return generatorType;
    }

    /**
     * The world's terrain (native generator + column queries). Server worlds build it eagerly (the stream
     * needs it); client and detached worlds on first use. Throws when the worldgen lib is unavailable.
     */
    public NativeTerrain terrain() {
        NativeTerrain t = terrain;
        if (t == null) {
            synchronized (terrainLock) {
                t = terrain;
                if (t == null) {
                    if (cleanedUp) {
                        throw new com.stonebreak.world.generation.TerrainClosedException("World is cleaned up");
                    }
                    World source = terrainSourceWorld();
                    if (source != null) {
                        t = source.terrain();
                        terrainBorrowed = true;
                        LOGGER.info("Client world borrows the integrated server's terrain (seed {}, {})", seed, generatorType);
                    } else {
                        t = NativeTerrain.create(seed, generatorType, terrainScale, climateLayout, heightCurve,
                            worldFeatures, standardShape, blockStates);
                    }
                    terrain = t;
                }
                if (cleanedUp) {
                    // cleanup() ran while this was being built (it takes the lock to hand the terrain over, so
                    // either it closed this one or it finished before the build): never hand out a dead world's
                    // terrain
                    throw new com.stonebreak.world.generation.TerrainClosedException("World is cleaned up");
                }
            }
        }
        return t;
    }

    /**
     * Lets this render-view world borrow {@code source}'s terrain instead of building its own (see
     * {@link #terrainSource}); asked on first use. Only a world with the same terrain identity is borrowed from.
     */
    public void setTerrainSource(java.util.function.Supplier<World> source) {
        this.terrainSource = source;
    }

    /** True when this world's terrain belongs to another world (a borrowed integrated-server terrain). */
    public boolean isTerrainBorrowed() {
        return terrainBorrowed;
    }

    private World terrainSourceWorld() {
        java.util.function.Supplier<World> s = terrainSource;
        if (s == null || mode != Mode.CLIENT) {
            return null;
        }
        World w;
        try {
            w = s.get();
        } catch (RuntimeException e) {
            return null;
        }
        return w != null && w != this && !w.isCleanedUp() && sameTerrainAs(w) ? w : null;
    }

    /**
     * Same terrain identity as {@code o}: seed, generator, scale, climate layout, height curve and Standard shape. (The
     * feature version is not compared: a client view does not know the saved world's, and the server's is the right
     * one - a client building its own uses the current version.)
     */
    boolean sameTerrainAs(World o) {
        return seed == o.seed && generatorType == o.generatorType && terrainScale == o.terrainScale
            && climateLayout == o.climateLayout && heightCurve == o.heightCurve && standardShape == o.standardShape;
    }

    /** The terrain if it was built, else null (never builds it). */
    public NativeTerrain terrainIfStarted() {
        return terrain;
    }

    public long getSeed() {
        return seed;
    }

    public Vector3f getSpawnPosition() {
        return new Vector3f(spawnPosition);
    }

    public void setSpawnPosition(Vector3f newSpawnPosition) {
        this.spawnPosition.set(newSpawnPosition);
    }

    /** The saved spawn ({@code WorldData.getSpawnPosition()}, double since Phase 4); stored as float here. */
    public void setSpawnPosition(org.joml.Vector3dc newSpawnPosition) {
        this.spawnPosition.set((float) newSpawnPosition.x(), (float) newSpawnPosition.y(), (float) newSpawnPosition.z());
    }

    public void setSpawnPosition(float x, float y, float z) {
        this.spawnPosition.set(x, y, z);
    }

    public com.stonebreak.blocks.furnace.FurnaceStateRegistry getFurnaceRegistry() {
        return containers.furnaces();
    }

    public com.stonebreak.blocks.anim.AnimatedBlockRegistry getAnimatedBlockRegistry() {
        return animatedBlockRegistry;
    }

    /** The recent one-off sounds this world's mobs can hear (#321); never null. */
    public com.stonebreak.mobs.entities.ai.perception.NoiseBus noiseBus() {
        if (noiseBus == null) {
            noiseBus = com.stonebreak.mobs.entities.ai.perception.NoiseBus.of(this);
        }
        return noiseBus;
    }

    /** Bind the authoritative clock (absolute world ticks) this world's simulation reads; null for none. */
    public void setWorldTicksSource(java.util.function.LongSupplier worldTicksSource) {
        this.worldTicksSource = worldTicksSource;
    }

    /** The authoritative world time in ticks ({@code TimeOfDay#getTotalTicks}), or -1 with no clock bound. */
    public long worldTicks() {
        java.util.function.LongSupplier source = worldTicksSource;
        return source != null ? source.getAsLong() : -1L;
    }

    /** Bind the clock this world's daylight follows; null restores full light. */
    public void setDaylightSource(java.util.function.DoubleSupplier daylightSource) {
        this.daylightSource = daylightSource;
    }

    /** Sky light right now, 0 (darkest night) to 1 (full day). */
    public float getDaylight() {
        java.util.function.DoubleSupplier source = daylightSource;
        return source != null ? (float) source.getAsDouble() : 1f;
    }

    /** Bind the clock the Shade's night fog follows ({@code ShadeNight}); null for none. */
    public void setNightFogSource(java.util.function.DoubleSupplier nightFogSource) {
        this.nightFogSource = nightFogSource;
    }

    /** How formed the Shade's night fog is right now, 0 (none) to 1 (full). */
    public float getNightFog() {
        java.util.function.DoubleSupplier source = nightFogSource;
        return source != null ? (float) source.getAsDouble() : 0f;
    }

    /**
     * This world's campfires: what is cooking on them and the goblin camps they anchor. Fed only
     * on authoritative worlds — a client draws a fire from its block and state string alone.
     */
    public com.stonebreak.blocks.campfire.CampfireRegistry getCampfireRegistry() {
        return containers.fires();
    }

    /** This world's goblin camps (server-side); never null. */
    public com.stonebreak.mobs.goblin.camp.CampRegistry goblinCamps() {
        return goblinCamps;
    }

    /** This world's chests, PER-WORLD like {@link #getFurnaceRegistry()}. */
    public com.stonebreak.blocks.container.ChestRegistry getChestRegistry() {
        return containers.chests();
    }

    /** This world's meat racks, PER-WORLD like {@link #getChestRegistry()}. */
    public com.stonebreak.blocks.meatrack.MeatRackRegistry getMeatRackRegistry() {
        return containers.racks();
    }

    /** Light sources in this world's unloaded cubes, still lighting their LOD terrain. */
    public com.stonebreak.rendering.lighting.RememberedLights getRememberedLights() {
        return rememberedLights;
    }

    public WorldConfiguration getConfig() {
        return config;
    }

    /** The far terrain of this rendered world, or null. */
    public OctreeLod octreeLod() {
        return octreeLod;
    }

    /** Hands over the far terrain, which closes with this world; the one before is closed now. Null: none. */
    public void attachOctreeLod(OctreeLod lod) {
        OctreeLod old = octreeLod;
        octreeLod = lod;
        if (old != null && old != lod) old.close();
        if (cleanedUp && lod != null) lod.close();
    }

    /** Stream: meshes waiting for the hand-out budget (debug). */
    public int getPendingMeshBuildCount() {
        StreamStats s = streamStats();
        return s == null ? 0 : (int) (s.cubesMeshing() + s.meshesPending());
    }

    /** Who finds ways for this world's mobs, if anybody has asked for one yet; else null. Any thread. */
    public com.stonebreak.mobs.entities.ai.nav.PathfindingService pathfindingIfStarted() {
        return pathfinding(false);
    }

    /** The same, begun when it is not; null once the world is closed. On the thread that simulates it. */
    public com.stonebreak.mobs.entities.ai.nav.PathfindingService pathfinding() {
        return pathfinding(true);
    }

    private com.stonebreak.mobs.entities.ai.nav.PathfindingService pathfinding(boolean start) {
        com.stonebreak.mobs.entities.ai.nav.PathfindingService service = pathfinding;
        if (service == null && !cleanedUp) {
            pathfinding = service = com.stonebreak.mobs.entities.ai.nav.PathfindingService.ofWorld(this, start);
        }
        return service;
    }

    // ===== lifecycle ============================================================================================

    /** World switch on the main thread: closes the far terrain, which holds files of the world's folder. */
    public void clearWorldData() {
        attachOctreeLod(null);
        spawnPosition.set(0, 100, 0);
    }

    /**
     * Releases everything: path searching, physics, the stream (saves and flushes when a store exists),
     * the store, the world, the generator. Call after every thread using the world stopped.
     */
    public void cleanup() {
        if (cleanedUp) {
            return;
        }
        if (!becomeOwner()) {
            // Freeing it under a running tick would take the game down with it. What is lost is this world's memory.
            LOGGER.error("The world is still ticking after {} s: it is left as it is", PATIENCE_SECONDS);
            cleanedUp = true;
            return;
        }
        try {
            close();
        } finally {
            owner.unlock();
        }
    }

    private void close() {
        cleanedUp = true;
        com.stonebreak.mobs.entities.ai.nav.PathfindingService.endIn(this);
        pathfinding = null;
        synchronized (this) {
            WorldAbi.sbg_world_set_physics(world, MemorySegment.NULL);
            if (physics != null) {
                physics.close();
                physics = null;
            }
        }
        attachOctreeLod(null);
        try {
            if (stream != null) {
                if (store != null) {
                    // Only what was given to the cubes already: the owners of the rest (the entity manager) may be torn down, and an empty
                    // snapshot would overwrite the saved entities. SaveService.close() asks them first.
                    try {
                        WorldHost.check(WorldAbi.sbg_world_flush(world, 1));
                    } catch (RuntimeException e) {
                        LOGGER.error("The last changes of the cubes could not be written down", e); // the stream and the store still close
                    }
                }
                // Table before the records that reference it; stream close = save everything + store flush.
                synchronized (commitLock) {
                    saveBlockStates();
                    vultureNests.saveLedger();
                    stream.close();
                }
            } else {
                saveBlockStates();
            }
            if (store != null) {
                store.close();
            }
        } catch (RuntimeException e) {
            LOGGER.error("World stream/store shutdown failed", e);
        }
        if (isRenderOnly()) {
            CubeRenderAssets.detach(voxels);
        }
        cubes.clear();
        readyColumns.clear();
        containers.close();
        WorldAbi.sbg_world_close(world);
        voxels.close();
        // Last: the native generator. Its own gate refuses new queries and waits for the ones in flight (the
        // weather relief thread, debug and spawn queries) before freeing it, so no thread can run on a destroyed generator. Taken under the build lock so a
        // terrain() racing this cleanup is either closed here or refuses (cleanedUp is already set).
        NativeTerrain t;
        boolean borrowed;
        synchronized (terrainLock) {
            t = terrain;
            terrain = null;
            borrowed = terrainBorrowed;
        }
        if (t != null && !borrowed) {
            t.close();   // a borrowed terrain is its owner's to close
        }
    }

    public boolean isCleanedUp() {
        return cleanedUp;
    }

    /**
     * True once {@link #cleanup()} started: the native world is (being) closed and every query answers its
     * closed default (AIR / {@link CubeWorld#MISSING} / MIN_Y / not loaded / not ready / no-op writes)
     * instead of reaching the freed {@link CubeWorld}. A per-tick system holding a world reference across a
     * world switch must skip a closed one.
     */
    public boolean isClosed() {
        return cleanedUp;
    }
}
