package com.stonebreak.world.fastlod;

import com.openmason.engine.voxel.world.CubeLod;
import com.openmason.engine.voxel.world.CubePos;
import com.openmason.engine.voxel.world.CubeStore;
import com.openmason.engine.voxel.world.LodEvents;
import com.openmason.engine.voxel.world.LodMesh;
import com.openmason.engine.voxel.world.LodPolicy;
import com.openmason.engine.voxel.world.LodStats;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.GenerationAbi;
import com.stonebreak.abi.GenerationAbi.sbg_lod_bands;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.config.Settings;
import com.stonebreak.rendering.lighting.SavedLightReader;
import com.stonebreak.world.World;
import com.stonebreak.world.generation.NativeTerrain;
import com.stonebreak.world.chunk.Cube;
import com.stonebreak.world.operations.WorldConfiguration;
import com.stonebreak.world.voxel.CubeEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.foreign.MemorySegment;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The far terrain of the RENDERED world: the native octree LOD ({@link CubeLod}, {@code cv_lod_*}). Its nodes are downsampled
 * from the real cubes (loaded ones, the integrated server's stored records in singleplayer, synthesized deep rock below
 * generated columns); land nobody explored comes from the world's generator without generating it
 * ({@link NativeTerrain#openFarLand}). GL-free: the GPU side is {@code rendering.gameWorld.fastlod.OctreeLodRenderer}, fed
 * through a {@link NodeSink}.
 *
 * <p><b>Threads.</b> Everything but {@link #close()} and the coverage queries runs on the world's OWNER thread (the
 * client main/GL thread, which also ticks the client stream): listeners note cubes and column readiness inside
 * {@code World.tickStream}, {@link #tick} runs once per frame from the renderer. {@link #close()} may come from
 * another thread (the session teardown releasing the shared cube store), so every native call holds this object's
 * monitor and a closed LOD ignores everything.
 *
 * <p><b>Lifetime.</b> The {@link CubeLod} reads the client world and (singleplayer) the integrated server's
 * {@link CubeStore}; both must outlive it. It closes with the world it is attached to (world switch /
 * cleanup, before the world closes) and through {@link #releaseStore} before the server closes its store.
 */
public final class OctreeLod implements AutoCloseable {

    private static final Logger LOGGER = LoggerFactory.getLogger(OctreeLod.class);

    /** Highest level built and persisted (level k node = 32 << k blocks; 8 = 8192-block nodes). */
    public static final int MAX_LEVEL = GenerationAbi.SBG_LOD_LEVELS;
    /** Levels a partly explored footprint is refined. */
    private static final int INCOMPLETE_DEPTH = 3;
    /** How long a column that just turned UNREADY makes newly shown LOD over it appear solid at once. */
    private static final long SNAP_WINDOW_NANOS = 600_000_000L;
    /** Node cache of the native LOD. */
    private static final long CACHE_BYTES = 192L << 20;

    /** What the renderer does with the node events of a tick (GL thread). */
    public interface NodeSink {
        /**
         * SHOW (replace = false) or UPDATE (replace = true) node (level, x, y, z) with {@code mesh} (valid only
         * during the call). {@code snap}: the node replaces detail that just stopped drawing - appear solid now.
         */
        void show(int level, long x, long y, long z, LodMesh mesh, boolean replace, boolean snap);

        /** HIDE: stop drawing the node (after its replacement had time to fade in). */
        void hide(int level, long x, long y, long z);
    }

    private static final Set<OctreeLod> LIVE = ConcurrentHashMap.newKeySet();

    private final World world;
    private final CubeStore store;
    private final Path storeDir;
    private CubeLod lod;
    /** Reads the far terrain's torches out of {@link #store}; null without a saved world. */
    private SavedLightReader savedLights;
    private volatile boolean closed;

    private final NativeTerrain terrain;
    private final NativeTerrain.FarLand land;
    /** How the generator was asked last ({@link #ask}): the quality and the ring. */
    private FastLodQuality askedQuality;
    private LodPolicy askedPolicy;
    /** Packed cube column ({@link #column}) -> when it went UNREADY. */
    private final Map<Long, Long> recentUnready = new HashMap<>();

    private long[] notes = new long[3 * 64];
    private int noteCount;

    private final CubeEvents.InstallListener installListener;
    private final CubeEvents.MeshConsumer meshListener;
    private final CubeEvents.ColumnReadinessListener readinessListener;

    private long viewX = Long.MIN_VALUE, viewY, viewZ;
    private LodPolicy viewPolicy;
    private final long[] viewer = new long[3];

    // Counters (owner thread writes, F3 reads).
    private volatile int lastEventCount;
    private volatile long showsTotal, hidesTotal;

    private OctreeLod(World world, CubeStore store, Path storeDir, CubeLod lod, NativeTerrain terrain,
                      NativeTerrain.FarLand land) {
        this.world = world;
        this.terrain = terrain;
        this.land = land;
        this.store = store;
        this.storeDir = storeDir;
        this.lod = lod;
        this.installListener = (w, cube) -> note(cube.cx(), cube.cy(), cube.cz());
        this.meshListener = (w, mesh) -> note(mesh.cx(), mesh.cy(), mesh.cz());
        this.readinessListener = new CubeEvents.ColumnReadinessListener() {
            @Override
            public void onColumnReady(World w, long cx, long cz) {
                setReady(cx, cz, true);
            }

            @Override
            public void onColumnUnready(World w, long cx, long cz) {
                setReady(cx, cz, false);
            }
        };
    }

    /**
     * Creates the octree LOD of a rendered (CLIENT) world, or null when the native LOD is unavailable or refused
     * the store (logged): no far terrain then. OWNER THREAD.
     *
     * @param cubeStore the integrated server's cube store (singleplayer / host: one store per directory - the
     *                  server's handle is shared, never reopened), or null (remote client: LOD from received
     *                  cubes only)
     * @param storeDir  where levels >= 1 persist (never the cube store's directory), or null: memory only
     */
    public static OctreeLod create(World world, CubeStore cubeStore, Path storeDir) {
        if (!CubeLod.isAvailable()) {
            LOGGER.warn("Octree LOD unavailable (native library lacks cv_lod): no far terrain");
            return null;
        }
        try {
            if (storeDir != null) {
                java.nio.file.Files.createDirectories(storeDir);
            }
            NativeTerrain terrain = world.terrain();
            // One more than ever call the generator: edits reach the far terrain while those wait.
            CubeLod.Config config = new CubeLod.Config(MAX_LEVEL, 0, 0, BlockType.STONE.getId(), contentVersion(),
                CACHE_BYTES, world.getConfig().getChunkBuildThreads() + 1, true);
            NativeTerrain.FarLand land = terrain.openFarLand();
            OctreeLod o = new OctreeLod(world, cubeStore, storeDir,
                CubeLod.create(world.voxels(), cubeStore, storeDir, config), terrain, land);
            try {
                o.ask(null);
                o.attach();
            } catch (RuntimeException e) {
                o.close();
                throw e;
            }
            LIVE.add(o);
            LOGGER.info("Octree LOD created: store={} dir={}", cubeStore != null ? "shared server store" : "none",
                storeDir);
            return o;
        } catch (Exception | LinkageError e) {
            LOGGER.error("Octree LOD creation failed (dir {}): no far terrain", storeDir, e);
            return null;
        }
    }

    /** Version of everything LOD-relevant: block ids/names/flags; a change wipes the persisted levels. */
    static long contentVersion() {
        long version = GenerationAbi.sbg_lod_content_version(GameContent.handle(), Settings.getInstance().getLeafTransparency() ? 1 : 0);
        if (version < 0) throw new IllegalStateException(GameLibrary.error());
        return version;
    }

    /** Tells the generator's side what quality and ring are wanted, when they changed. OWNER THREAD. */
    private void ask(LodPolicy policy) {
        WorldConfiguration config = world.getConfig();
        FastLodQuality quality = config.getLodQuality();
        if (quality != askedQuality) {
            lod.setSource(land.source(quality, config.getChunkBuildThreads()));
        }
        if (policy != null && (quality != askedQuality || !policy.equals(askedPolicy))) {
            terrain.lodRing(config.getHorizontalRenderRadiusBlocks(), policy.radius(), policy.blocksPerCell());
            askedPolicy = policy;
        }
        askedQuality = quality;
    }

    private void attach() {
        world.addInstallListener(installListener);
        world.addMeshConsumer(meshListener);
        world.addColumnReadinessListener(readinessListener);
        // Columns that turned READY before the LOD existed.
        java.util.HashSet<CubePos> seen = new java.util.HashSet<>();
        for (Cube cube : world.getLoadedCubes()) {
            CubePos col = new CubePos(cube.cx(), 0, cube.cz());
            if (seen.add(col) && world.isColumnReady(cube.cx(), cube.cz())) {
                lod.setColumnReady(cube.cx(), cube.cz(), true);
            }
        }
    }

    /**
     * Lights the terrain of cubes not loaded yet by the torches in their records. OWNER THREAD, once.
     *
     * @param cubesDir directory of the cube store this LOD was created with
     */
    public synchronized void readSavedLights(Path cubesDir, double x, double z) {
        if (closed || store == null || savedLights != null) {
            return;
        }
        savedLights = SavedLightReader.start(world, store, cubesDir, x, z);
    }

    public boolean isClosed() {
        return closed;
    }

    private synchronized void note(long cx, long cy, long cz) {
        if (closed) {
            return;
        }
        if (noteCount + 3 > notes.length) {
            notes = java.util.Arrays.copyOf(notes, notes.length * 2);
        }
        notes[noteCount++] = cx;
        notes[noteCount++] = cy;
        notes[noteCount++] = cz;
    }

    private synchronized void setReady(long cx, long cz, boolean ready) {
        if (closed) {
            return;
        }
        if (!ready) {
            recentUnready.put(column(cx, cz), System.nanoTime());
        }
        try {
            lod.setColumnReady(cx, cz, ready);
        } catch (RuntimeException e) {
            LOGGER.error("cv_lod_set_column_ready({}, {}) failed", cx, cz, e);
        }
    }

    /**
     * OWNER THREAD, once per frame after the stream tick: notes the cubes seen since the last tick, updates the
     * view when the viewer block or the policy changed, ticks the LOD and hands every node event to {@code sink}. FALLBACK
     * events only say that a footprint is not built yet: nothing else would draw it.
     *
     * @param policy null = draw nothing (LOD switched off)
     */
    public synchronized void tick(double vx, double vy, double vz, LodPolicy policy, long maxMeshBytes,
                                  NodeSink sink) {
        if (closed) {
            return;
        }
        long now = System.nanoTime();
        if (!recentUnready.isEmpty()) {
            recentUnready.values().removeIf(t -> now - t > SNAP_WINDOW_NANOS);
        }
        if (noteCount > 0) {
            lod.noteCubes(java.util.Arrays.copyOf(notes, noteCount));
            noteCount = 0;
        }
        ask(policy);
        long bx = (long) Math.floor(vx), by = (long) Math.floor(vy), bz = (long) Math.floor(vz);
        if (bx != viewX || by != viewY || bz != viewZ || !java.util.Objects.equals(policy, viewPolicy)) {
            viewX = bx;
            viewY = by;
            viewZ = bz;
            viewPolicy = policy;
            if (policy == null) {
                lod.setView(new long[0], new LodPolicy(48, 0, 0, 0, -1));
            } else {
                viewer[0] = bx;
                viewer[1] = by;
                viewer[2] = bz;
                lod.setView(viewer, policy);
            }
        }
        LodEvents events = lod.tick(maxMeshBytes);
        int n = events.count();
        lastEventCount = n;
        for (int i = 0; i < n; i++) {
            int type = events.type(i);
            int level = events.level(i);
            long x = events.x(i), y = events.y(i), z = events.z(i);
            try {
                switch (type) {
                    case CubeLod.EV_SHOW, CubeLod.EV_UPDATE -> {
                        LodMesh mesh = lod.mesh(events.mesh(i));
                        boolean snap = type == CubeLod.EV_SHOW && touchesRecentUnready(level, x, z);
                        sink.show(level, x, y, z, mesh, type == CubeLod.EV_UPDATE, snap);
                        showsTotal++;
                    }
                    case CubeLod.EV_HIDE -> {
                        sink.hide(level, x, y, z);
                        hidesTotal++;
                    }
                    default -> { }
                }
            } catch (RuntimeException e) {
                LOGGER.error("Octree LOD event {} (L{} {}, {}, {}) failed", type, level, x, y, z, e);
            }
        }
    }

    /** True when node/footprint (level, x, z) holds a column that went UNREADY within the snap window. */
    private boolean touchesRecentUnready(int level, long x, long z) {
        if (recentUnready.isEmpty()) {
            return false;
        }
        return recentUnready.keySet().stream().anyMatch(k -> (columnX(k) >> level) == x && (columnZ(k) >> level) == z);
    }

    private static long column(long cx, long cz) {
        return (cx << 32) | (cz & 0xFFFFFFFFL);
    }

    private static long columnX(long k) {
        return k >> 32;
    }

    private static long columnZ(long k) {
        return (int) k;
    }

    /** Everything in range is drawn at its level and nothing is being built. */
    public boolean isSettled() {
        LodStats s = stats();
        return s != null && s.idle() && s.fallbackFootprints() == 0 && s.drawnNodes() > 0;
    }

    public int lastEventCount() {
        return lastEventCount;
    }

    public long showsTotal() {
        return showsTotal;
    }

    public long hidesTotal() {
        return hidesTotal;
    }

    /** Native counters, or null once closed. */
    public synchronized LodStats stats() {
        return closed ? null : lod.stats();
    }

    /** The bands of a quality ({@link FastLodQuality#blocksPerCell()}) out to {@code radiusBlocks}. */
    public static LodPolicy policy(int blocksPerCell, int radiusBlocks, int renderRadiusBlocks) {
        try (Scratch s = Scratch.open()) {
            MemorySegment bands = s.bytes(sbg_lod_bands.BYTES);
            GenerationAbi.sbg_lod_policy(blocksPerCell, radiusBlocks, renderRadiusBlocks, bands);
            return new LodPolicy(sbg_lod_bands.get_blocks_per_cell(bands), sbg_lod_bands.get_level(bands), radiusBlocks, INCOMPLETE_DEPTH,
                sbg_lod_bands.get_standby(bands));
        }
    }

    /**
     * Closes every live octree LOD reading {@code store} (the session closes the integrated server's world, and
     * with it the store, after this). Any thread.
     */
    public static void releaseStore(CubeStore store) {
        if (store == null) {
            return;
        }
        List<OctreeLod> users = new ArrayList<>();
        for (OctreeLod o : LIVE) {
            if (o.store == store) {
                users.add(o);
            }
        }
        for (OctreeLod o : users) {
            o.close();
        }
    }

    /** Waits for running jobs, commits the persisted levels, frees the LOD. Any thread; idempotent. */
    @Override
    public void close() {
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            LIVE.remove(this);
            if (savedLights != null) {
                savedLights.close();
            }
            try {
                world.removeInstallListener(installListener);
                world.removeMeshConsumer(meshListener);
                world.removeColumnReadinessListener(readinessListener);
            } catch (RuntimeException ignored) {
                // world already torn down
            }
            land.close();   // first: the LOD waits for its calls into the generator
            try {
                lod.close();
            } catch (RuntimeException e) {
                LOGGER.error("Octree LOD close failed", e);
            }
            lod = null;
            recentUnready.clear();
        }
        LOGGER.info("Octree LOD closed (dir {})", storeDir);
    }
}
