package com.stonebreak.rendering.gameWorld.regions;

import com.openmason.engine.voxel.terrain.MasonTerrain;
import com.openmason.engine.voxel.terrain.TerrainCubes;
import com.stonebreak.world.operations.WorldConfiguration;
import org.lwjgl.opengl.GL;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The near world's terrain on the GPU: the one {@link TerrainCubes} of the engine's native terrain pass, with
 * Stonebreak's values and switches. {@link CubeTerrain} feeds it the rendered world's meshes; the world, shadow and water
 * renderers bind their shaders and tell it what to draw.
 *
 * <p>Switches: {@code -Dstonebreak.regions=off} no terrain, {@code .gpucull=off} cull on the CPU, {@code .hiz=off}
 * ({@code -Dopenmason.hiz=off}) no occlusion, {@code .viscull=off} no visibility walk. GL thread only, but for
 * {@link #stats()} and {@link #peek()}.
 */
public final class NearTerrain {

    private static final Logger LOGGER = LoggerFactory.getLogger(NearTerrain.class);

    /** How far a model may reach past its cube: 4 cells and a little (CV_MODEL_CORNER_MAX). */
    private static final float MODEL_REACH = 5f;
    /** Room for the water shader's waves, clamped to +-0.18 there. */
    private static final float WAVE_REACH = 0.25f;
    /** Most boxes for cubes that are not loaded, a frame. */
    private static final int MAX_PROXIES = 4096;

    private static volatile NearTerrain instance;
    private static volatile Boolean enabled;

    private final TerrainCubes cubes = MasonTerrain.shared().createCubes(new TerrainCubes.Settings(
        WorldConfiguration.MIN_CUBE_Y, WorldConfiguration.MAX_CUBE_Y, MODEL_REACH, WAVE_REACH, on("stonebreak.gpucull"),
        on("stonebreak.hiz") && on("openmason.hiz"), on("stonebreak.viscull"), MAX_PROXIES));
    private volatile TerrainCubes.Stats stats = TerrainCubes.Stats.NONE;
    private volatile boolean handover;
    private boolean refusalLogged;

    private NearTerrain() {
    }

    private static boolean on(String property) {
        String value = System.getProperty(property, "on");
        return !"off".equalsIgnoreCase(value) && !"false".equalsIgnoreCase(value);
    }

    /** Whether terrain draws at all; the first call must come from the GL thread. */
    public static boolean isEnabled() {
        Boolean value = enabled;
        if (value == null) {
            try {
                value = on("stonebreak.regions") && GL.getCapabilities().OpenGL33;
            } catch (IllegalStateException e) {
                return false; // no context on this thread: undecided
            }
            enabled = value;
            LOGGER.info("[NearTerrain] {}", value ? "native terrain pass" : "disabled (terrain will not draw)");
        }
        return value;
    }

    public static synchronized NearTerrain getInstance() {
        if (instance == null) instance = new NearTerrain();
        return instance;
    }

    /** The instance if there is one yet (overlay, capture hooks), else null. */
    public static NearTerrain peek() {
        return instance;
    }

    /** The native pass: what draws. */
    public TerrainCubes cubes() {
        return cubes;
    }

    /** Frame boundary, before the first draw. */
    public void beginFrame() {
        cubes.beginFrame();
        stats = cubes.stats();
        if (stats.gpuCull() < 0 && !refusalLogged) {
            refusalLogged = true;
            LOGGER.error("[NearTerrain] the driver refused the culling kernels; culling on the CPU from now on");
        }
    }

    /** While on, cubes of columns that are not ready stay hidden: the far LOD draws there. */
    public void setHandover(boolean on) {
        handover = on;
        cubes.setHandover(on);
    }

    public boolean handover() {
        return handover;
    }

    /** What is held, and what the last finished frame drew. Any thread. */
    public TerrainCubes.Stats stats() {
        return stats;
    }
}
