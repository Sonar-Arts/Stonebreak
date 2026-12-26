package com.stonebreak.rendering.lighting;

import com.openmason.engine.rendering.lighting.MasonLights;

/**
 * The game's side of the engine's point lights (OpenMason #131): every light's reach. The shading GLSL is the engine's
 * ({@code /shaders/lighting/point_lights.glsl}); file-backed shaders include it, the model pass brings it along.
 */
public final class PointLightGlsl {

    /** Near lights with a shadow and bounce slot (the engine block's {@code MAX_POINT_LIGHTS}). */
    public static final int MAX_LIGHTS = MasonLights.MAX_NEAR;

    /** Reach of every point light, blocks; the shadow projection and bounce volumes are sized to it. */
    public static final float RADIUS = 9.5f;

    private PointLightGlsl() {}
}
