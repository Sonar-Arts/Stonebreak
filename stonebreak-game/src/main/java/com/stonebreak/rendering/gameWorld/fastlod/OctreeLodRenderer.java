package com.stonebreak.rendering.gameWorld.fastlod;

import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.openmason.engine.voxel.terrain.MasonTerrain;
import com.openmason.engine.voxel.terrain.TerrainNodes;
import com.openmason.engine.voxel.world.CubeStore;
import com.openmason.engine.voxel.world.LodMesh;
import com.openmason.engine.voxel.world.LodPolicy;
import com.openmason.engine.voxel.world.LodStats;
import com.stonebreak.world.World;
import com.stonebreak.world.fastlod.OctreeLod;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Matrix4fc;
import org.lwjgl.opengl.GL11;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * GPU side of the far terrain ({@link OctreeLod}): creates the rendered world's LOD, ticks it once per frame and keeps one
 * GPU mesh per drawn node.
 *
 * <p><b>Meshes.</b> The engine's terrain pass holds them ({@link TerrainNodes}): 16-byte quads, terrain
 * and the tops of fluid cells, in a few shared buffers, all solid nodes in one draw call. The world shader's node-mode pull
 * path decodes them ({@code aOrigin.w = -(4 + level)}: corner = cell * 2^level blocks + the node's origin); the water tops
 * draw through {@code water_quads.vert}'s node path in the water pass.
 *
 * <p><b>Handover.</b> SHOW fades a node in (screen-door {@code u_lodFade}), or shows it solid at once when the
 * detail under it just stopped drawing; HIDE keeps the node drawn, unfaded, for {@link #HIDE_HOLD_SECONDS} so the
 * nodes or detail that replace it are already there, then frees it.
 *
 * <p>GL-thread confined. {@code -Dstonebreak.octreeLod=off}: no far terrain (smoke runs of the detail alone).
 */
public final class OctreeLodRenderer {

    private static final Logger LOGGER = LoggerFactory.getLogger(OctreeLodRenderer.class);

    /** How long a hidden node keeps drawing (its replacement fades in over ~0.3 s). */
    static final float HIDE_HOLD_SECONDS = 0.45f;
    static final float FADE_IN_PER_SEC = 3.5f;
    /** Mesh bytes handed out per frame for roots not touched by readiness changes. */
    static final long MESH_BYTES_PER_TICK = 8L << 20;
    private static final float MAX_FRAME_DT = 0.1f;
    /** Far terrain lies a constant few depth units behind near ground of the same plane, which differs only by rounding. */
    private static final float LOD_DEPTH_SLOPE = 0.0f, LOD_DEPTH_UNITS = 4.0f;

    private static final boolean ENABLED =
        !"off".equalsIgnoreCase(System.getProperty("stonebreak.octreeLod", "on"));

    private static volatile OctreeLodRenderer active;

    private final TerrainNodes nodes = MasonTerrain.shared().createNodes(FADE_IN_PER_SEC, HIDE_HOLD_SECONDS);
    /**
     * Nearest node first (2026-11-20): the nodes came in map order, so far terrain was often shaded before the near
     * terrain hiding it; front to back lets depth testing reject it first (about half the GPU
     * time). {@code -Dstonebreak.sortFrontToBack=off} keeps map order.
     */
    static final boolean FRONT_TO_BACK =
        !"off".equalsIgnoreCase(System.getProperty("stonebreak.sortFrontToBack", "on"));

    /** Whether the terrain passes draw nearest first ({@code -Dstonebreak.sortFrontToBack}). */
    public static boolean frontToBack() {
        return FRONT_TO_BACK;
    }
    private OctreeLod bound;
    /** The world whose LOD could not be made or failed (not tried again every frame). */
    private World failedFor;
    private long lastFrameNanos;

    private final OctreeLod.NodeSink sink = new OctreeLod.NodeSink() {
        @Override
        public void show(int level, long x, long y, long z, LodMesh mesh, boolean replace, boolean snap) {
            nodes.show(mesh, snap);
        }

        @Override
        public void hide(int level, long x, long y, long z) {
            nodes.hide(level, x, y, z);
        }
    };

    private final LodDepthPass depthPass;

    public OctreeLodRenderer(LodDepthPass depthPass) {
        this.depthPass = depthPass;
        active = this;
    }

    /** The live octree LOD this renderer draws, or null. */
    public OctreeLod octree() {
        OctreeLod o = bound;
        return o != null && !o.isClosed() ? o : null;
    }

    // ─── per-frame update ────────────────────────────────────────────────────────────────────────────────────

    /**
     * GL / owner thread, once per frame after the stream tick: creates the world's octree LOD when missing, ticks it from
     * the viewer position and applies the events.
     */
    public void update(World world, double vx, double vy, double vz) {
        OctreeLod o = null;
        if (ENABLED && world != null && world.isRenderOnly()) {
            o = world.octreeLod();
            if (o == null && failedFor != world) {
                o = createFor(world, vx, vz);
                if (o != null) {
                    world.attachOctreeLod(o);
                } else {
                    failedFor = world;
                }
            }
            if (o != null && o.isClosed()) {
                o = null;
            }
        }
        if (o != bound) {
            nodes.clear();
            bound = o;
            boundNanos = System.nanoTime();
            settledLogged = false;
        }
        if (o == null) {
            return;
        }
        WorldConfiguration config = world.getConfig();
        LodPolicy policy = null;
        if (config.isLodEnabled() && config.getLodRange() > 0) {
            int radius = (config.getRenderDistance() + config.getLodRange()) * WorldConfiguration.CHUNK_SIZE;
            policy = OctreeLod.policy(config.getLodQuality().blocksPerCell(), radius,
                config.getHorizontalRenderRadiusBlocks());
        }
        try {
            o.tick(vx, vy, vz, policy, MESH_BYTES_PER_TICK, sink);
            maybeLog(o);
        } catch (RuntimeException e) {
            LOGGER.error("Octree LOD tick failed; closing it (no far terrain)", e);
            failedFor = world;
            world.attachOctreeLod(null);
            nodes.clear();
            bound = null;
        }
    }

    /**
     * Which cube store and LOD directory the rendered world's LOD uses: singleplayer / host = the integrated
     * server's store (shared handle) and {@code <world>/lod}; the menu showcase = its cache folder; a remote client
     * = no store and a per-seed folder next to the worlds.
     */
    private static OctreeLod createFor(World world, double vx, double vz) {
        CubeStore store = null;
        Path cubesDir = null;
        Path dir = null;
        try {
            var server = com.stonebreak.network.MultiplayerSession.getServer();
            var ctx = server != null ? server.worldContext() : null;
            var level = ctx != null ? ctx.serverLevel() : null;
            if (level != null) {
                store = level.world().cubeStore();
                cubesDir = level.world().cubeStoreDir();
                String cache = level.lodCachePath();
                if (cache != null && !cache.isEmpty()) {
                    dir = Paths.get(cache, "lod");
                }
            } else {
                // A DaedalusTGM-Exp world's climate layout (belts keeps the pre-layout folder name) and height curve (v1
                // keeps the old name) are its own terrain; Standard worlds ignore both, so their name never carries them.
                boolean daedalus = world.getGeneratorType() == com.stonebreak.world.generation.TerrainGeneratorType.DIFFUSION;
                var climate = world.getClimateLayout();
                String layoutSuffix = !daedalus || climate == com.stonebreak.world.generation.ClimateLayout.DEFAULT
                    ? "" : "-" + climate.name();
                if (daedalus && world.getHeightCurve() != com.stonebreak.world.generation.HeightCurveVersion.V1) {
                    layoutSuffix += "-c" + world.getHeightCurve().number();
                }
                // Standard shape 1 keeps the old name; later shapes are their own terrain
                if (!daedalus && world.getStandardShape() != com.stonebreak.world.generation.StandardShapeVersion.V1) {
                    layoutSuffix += "-s" + world.getStandardShape().number();
                }
                // Two servers with the same seed are not the same world, nor are two terrain models (review-java
                // LOW 3): the store is keyed by the server's address and, for Daedalus worlds, the model too.
                var view = com.stonebreak.network.MultiplayerSession.getClient();
                if (view != null) {
                    String model = daedalus ? view.serverTerrainModel().path() + "|" + view.serverTerrainModel().contentId()
                        : "";
                    if (!view.serverKey().isEmpty() || !model.isEmpty()) {
                        layoutSuffix += "-" + shortHash(view.serverKey() + "#" + model);
                    }
                }
                dir = com.stonebreak.world.save.WorldStorage.menuShowcaseDir().getParent().resolve("remote-lod")
                    .resolve(world.getSeed() + "-" + world.getGeneratorType() + "-" + world.getTerrainScale()
                        + layoutSuffix);
            }
        } catch (RuntimeException e) {
            LOGGER.warn("Octree LOD: no store/dir ({}); memory only", e.toString());
        }
        OctreeLod lod = OctreeLod.create(world, store, dir);
        if (lod != null && cubesDir != null) {
            lod.readSavedLights(cubesDir, vx, vz);
        }
        return lod;
    }

    /** 12 hex digits of SHA-256: a folder-name-safe key part. */
    private static String shortHash(String text) {
        try {
            byte[] d = java.security.MessageDigest.getInstance("SHA-256")
                .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(d, 0, 6);
        } catch (java.security.NoSuchAlgorithmException e) {
            return Integer.toHexString(text.hashCode());
        }
    }

    // ─── drawing ─────────────────────────────────────────────────────────────────────────────────────────────

    /**
     * Opaque LOD terrain: moves the fades on once a frame, picks the nodes inside the render-space {@code viewProj} and
     * draws them with the bound world shader (polygon offset: detail wins coplanar ground). {@link #drawWater}
     * draws the same nodes' water.
     */
    public void drawTerrain(ShaderProgram shader, Matrix4fc viewProj) {
        long now = System.nanoTime();
        float dt = lastFrameNanos == 0L ? 0f : Math.min((now - lastFrameNanos) * 1e-9f, MAX_FRAME_DT);
        lastFrameNanos = now;
        if (nodes.view(viewProj, dt, FRONT_TO_BACK) == 0) {
            return;
        }
        GL11.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
        GL11.glPolygonOffset(LOD_DEPTH_SLOPE, LOD_DEPTH_UNITS);
        depthPass.draw(shader, () -> nodes.drawSolid(TerrainNodes.Layer.TERRAIN));
        // The few that cross-fade are cut out pixel by pixel: shaded straight away.
        nodes.drawFading(TerrainNodes.Layer.TERRAIN, shader.getUniformLocation("u_lodFade"));
        GL11.glPolygonOffset(0f, 0f);
        GL11.glDisable(GL11.GL_POLYGON_OFFSET_FILL);
    }

    /** The water tops of the view's nodes, through the bound water shader; the water pass's depth and colour rounds. */
    public void drawWater(ShaderProgram waterShader) {
        nodes.drawSolid(TerrainNodes.Layer.WATER);
        nodes.drawFading(TerrainNodes.Layer.WATER, waterShader.getUniformLocation("uLodFade"));
    }

    private static final boolean LOG = Boolean.getBoolean("stonebreak.octreeLod.log");
    private long lastLogNanos;
    private long boundNanos;
    private boolean settledLogged;

    /** {@code -Dstonebreak.octreeLod.log=true}: one status line every 5 s and when all of it was there first (smoke runs). */
    private void maybeLog(OctreeLod o) {
        if (!LOG) {
            return;
        }
        long now = System.nanoTime();
        if (!settledLogged && now - boundNanos > 100_000_000L && o.isSettled()) {
            settledLogged = true;
            System.out.printf("[octree-lod] complete %.2f s after it began%n", (now - boundNanos) * 1e-9);
        }
        if (now - lastLogNanos < 5_000_000_000L) {
            return;
        }
        lastLogNanos = now;
        LodStats s = o.stats();
        TerrainNodes.Stats held = nodes.stats();
        System.out.println("[octree-lod] nodes " + held.nodes() + " per level "
            + java.util.Arrays.toString(java.util.Arrays.copyOf(held.perLevel(), OctreeLod.MAX_LEVEL + 1)) + ", drawn "
            + held.drawn() + ", culled " + held.culled() + ", gpu " + (held.bytes() >> 10) + " KiB, shows " + o.showsTotal() + ", hides " + o.hidesTotal()
            + (s == null ? "" : ", not built yet " + s.fallbackFootprints() + ", surfaces " + s.gridsSampledTotal() + " (failing "
            + s.gridsFailing() + "), built " + s.nodesBuiltTotal() + ", loaded " + s.nodesLoadedTotal() + ", meshes "
            + s.meshesBuiltTotal() + ", dirty " + s.nodesDirty() + ", jobs " + s.jobsQueued() + "+" + s.jobsRunning()
            + ", standby " + s.standbyNodes() + ", ready cols " + s.readyColumns() + ", tick " + s.tickUsLast()
            + " us (max " + s.tickUsMax() + "), errors " + s.errorsTotal()));
    }

    /** GL thread: frees every node mesh (renderer shutdown). */
    public void cleanup() {
        nodes.close();
        bound = null;
        if (active == this) {
            active = null;
        }
    }

    // ─── F3 ──────────────────────────────────────────────────────────────────────────────────────────────────

    /** F3 rows ({label, value}) of the live octree LOD. */
    public static List<String[]> rows() {
        List<String[]> rows = new ArrayList<>();
        OctreeLodRenderer r = active;
        if (r == null) {
            return rows;
        }
        OctreeLod o = r.octree();
        if (o == null) {
            rows.add(new String[] {"Octree LOD", ENABLED ? "none (not a rendered world, or it failed)"
                : "off (-Dstonebreak.octreeLod=off)"});
            return rows;
        }
        LodStats s = o.stats();
        TerrainNodes.Stats held = r.nodes.stats();
        rows.add(new String[] {"Octree LOD", String.format("%d nodes (%d drawn, %d culled, %d draws), %.1f MiB GPU, %d not built yet",
            held.nodes(), held.drawn(), held.culled(), held.draws(), held.bytes() / (1024.0 * 1024.0),
            s == null ? 0 : s.fallbackFootprints())});
        if (s != null) {
            rows.add(new String[] {"LOD Build", String.format(
                "%d dirty, %d+%d jobs, %d built, %d loaded, %d meshes, %d cached (%.0f MiB)",
                s.nodesDirty(), s.jobsQueued(), s.jobsRunning(), s.nodesBuiltTotal(), s.nodesLoadedTotal(),
                s.meshesBuiltTotal(), s.nodesCached(), s.cacheBytes() / (1024.0 * 1024.0))});
            rows.add(new String[] {"LOD Surfaces", String.format("%d sampled, %d to ask for again", s.gridsSampledTotal(),
                s.gridsFailing())});
            rows.add(new String[] {"LOD Tick", String.format("%d us (max %d), select %d us, %d standby, %d errors",
                s.tickUsLast(), s.tickUsMax(), s.selectUsLast(), s.standbyNodes(), s.errorsTotal())});
        }
        return rows;
    }
}
