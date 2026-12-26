package com.stonebreak.rendering.gameWorld.fog;

import com.openmason.engine.atmosphere.FogMap;
import com.openmason.engine.atmosphere.FogSettings;
import com.openmason.engine.atmosphere.SkyState;
import com.stonebreak.world.ShadeNight;
import com.stonebreak.world.generation.TerrainGenerator;
import org.joml.Vector3dc;
import org.joml.Vector3f;

/**
 * The Shade's night fog: what is the game's of it. A layer {@link #DEPTH} blocks deep lying on Shade ground
 * ({@link ShadeFogMap}), forming as the sun sets and burning off just after it rises. Drawing it is the engine's: the
 * ground fog of its fog model ({@code /shaders/atmosphere/fog.glsl}, OpenMason #187), which every pass that fogs a
 * surface shows without knowing; {@link AtmosphereFog} hands it this frame's values.
 */
public final class ShadeFog implements AutoCloseable {

    /** Blocks above the ground the fog reaches: into the dry oak canopy and a little over it. */
    static final float DEPTH = 10f;
    /** Below the ground the fog fades out over this many blocks, so caves under the Shade stay clear. */
    static final float BELOW = 6f;
    /** Extinction per block in the thick of the fog: about 30 blocks of sight inside it. */
    static final float DENSITY = 0.08f;
    /**
     * Blocks of fog the camera sees in every direction, the sky overhead included, while it stands in the thick of
     * the layer; less as it climbs out.
     */
    static final float HAZE = 24f;
    /**
     * Least luminance of the fog by night, and how much a full moon adds: the night sky's horizon is all but black,
     * and fog held to it vanished at midnight.
     */
    static final float NIGHT_LUMINANCE = 0.09f;
    static final float MOON_LUMINANCE = 0.08f;
    /** The fog's hue at unit luminance: a cool, moonlit grey. */
    private static final Vector3f HUE = new Vector3f(0.90f, 1.00f, 1.15f);

    private final ShadeFogMap shade = new ShadeFogMap();
    private final FogMap map = new FogMap(ShadeFogMap.CELLS, ShadeFogMap.CELL);
    /** The window {@link #map} holds; null = none of this world's. */
    private ShadeFogMap.Grid held;
    private float strength;
    private final Vector3f color = new Vector3f();

    /** The layer's look, for the engine's fog settings. */
    static void look(FogSettings.Ground ground) {
        ground.density = DENSITY;
        ground.depth = DEPTH;
        ground.below = BELOW;
        ground.haze = HAZE;
    }

    /**
     * Takes this frame's fog. With {@code active} false (the camera underwater) or no sky there is none; the map still
     * follows the camera, so it is ready by sunset.
     */
    public void prepare(boolean active, SkyState sky, TerrainGenerator terrain, Vector3dc camera) {
        shade.focus(camera.x(), camera.z(), terrain);
        ShadeFogMap.Grid grid = shade.grid();
        if (grid != held) {
            if (grid != null) hold(grid);
            held = grid;
        }
        strength = active && sky != null && held != null ? ShadeNight.fogStrength(sky.sunDir().y) : 0f;
        if (strength > 0f) lightOf(sky, color);
    }

    private void hold(ShadeFogMap.Grid grid) {
        FogMap.Fill fill = cells -> {
            for (long z = cells.z(); z < cells.z() + cells.height(); z++) {
                for (long x = cells.x(); x < cells.x() + cells.width(); x++) {
                    cells.put(grid.coverageOf(x, z), grid.groundOf(x, z));
                }
            }
        };
        if (held == null) {
            map.restart(grid.x(), grid.z(), fill);
        } else {
            map.move(grid.x(), grid.z(), fill);
        }
    }

    /**
     * The light the fog scatters: the sky's at dusk; by night the moon keeps it a faint pale grey that reads against
     * the dark ground without glowing.
     */
    static Vector3f lightOf(SkyState sky, Vector3f dest) {
        Vector3f horizon = sky.horizon();
        float lum = 0.3f * horizon.x + 0.55f * horizon.y + 0.15f * horizon.z;
        return dest.set(HUE).mul(Math.max(lum, NIGHT_LUMINANCE + MOON_LUMINANCE * sky.moonLight()));
    }

    /** How formed the fog is this frame, 0 (none) to 1. */
    public float strength() {
        return strength;
    }

    /** The light it scatters toward the eye, scene space. */
    public Vector3f color() {
        return color;
    }

    /** Where it lies. */
    FogMap map() {
        return map;
    }

    @Override
    public void close() {
        shade.close();
        map.close();
        strength = 0f;
    }
}
