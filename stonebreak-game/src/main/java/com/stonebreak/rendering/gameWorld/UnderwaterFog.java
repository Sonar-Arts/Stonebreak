package com.stonebreak.rendering.gameWorld;

import org.joml.Vector3f;

import com.stonebreak.world.operations.WorldConfiguration;

/**
 * What the passes that draw while the eye is underwater share.
 *
 * <p>The water's volume itself - light dying with distance, daylight scattered back, darker with depth, caustics
 * and sun shafts - is ONE full-screen pass over the finished frame: the engine's underwater pass, driven by
 * {@code water.UnderwaterRenderer} from the scene's depth. So every surface (terrain, mobs, drops, particles,
 * the water's own underside) is fogged identically and gradually, and the shaders that draw them add no
 * underwater fog of their own ({@link #SHADER_FOG_DENSITY}).
 *
 * <p>Depth is measured against the surface of the body the camera is actually in ({@link #setSurface}, measured
 * each frame by {@code water.WaterSurface}), so a mountain lake or a flooded cave darkens with its own depth;
 * until a surface is set it is the world's sea level.
 */
public final class UnderwaterFog {

    /**
     * The colour the frame's background is filled with underwater (the sky is not drawn there) and the colour the
     * water's underside mirrors past the critical angle. The underwater pass replaces the background with the
     * water's in-scattered light, so this only shows as that mirror.
     */
    public static final Vector3f COLOR = new Vector3f(0.05f, 0.2f, 0.35f);

    /** Underwater fog the world, entity and drop shaders apply themselves: none, the underwater pass does it. */
    public static final float SHADER_FOG_DENSITY = 0.0f;

    /** World height of the surface above the camera: this frame's, or the sea's. */
    private static volatile float surfaceY = WorldConfiguration.SEA_LEVEL;

    private UnderwaterFog() {
    }

    /** Sets the surface of the water the camera is in (world height), for this frame's passes. */
    public static void setSurface(float worldY) {
        surfaceY = worldY;
    }

    /** Back to the world's sea level (no world, tests). */
    public static void resetSurface() {
        surfaceY = WorldConfiguration.SEA_LEVEL;
    }

    /** The surface the water's depth is measured against (world height). */
    public static float surface() {
        return surfaceY;
    }

    /** How far under that surface a camera at {@code cameraY} is, in blocks (0 above it). */
    public static float depth(float cameraY) {
        return Math.max(surfaceY - cameraY, 0.0f);
    }
}
