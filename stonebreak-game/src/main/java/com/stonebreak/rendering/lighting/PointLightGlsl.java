package com.stonebreak.rendering.lighting;

import com.openmason.engine.rendering.lighting.MasonLights;

/**
 * The game's side of the engine's point lights (OpenMason #131): the shading GLSL is the engine's
 * ({@code /shaders/lighting/point_lights.glsl}, {@link com.openmason.engine.rendering.lighting.PointLightGlsl}),
 * spliced inline by renderers that assemble their shader source (the SBE entity renderer); file-backed shaders
 * include it directly. What stays here is the game's value: every light's reach.
 */
public final class PointLightGlsl {

    /** Near lights with a shadow and bounce slot (the engine block's {@code MAX_POINT_LIGHTS}). */
    public static final int MAX_LIGHTS = MasonLights.MAX_NEAR;

    /** Reach of every point light, blocks; the shadow projection and bounce volumes are sized to it. */
    public static final float RADIUS = 9.5f;

    /** The engine's point_lights.glsl with its includes resolved (the light block, shadows, bounce). */
    public static final String SOURCE = com.openmason.engine.rendering.lighting.PointLightGlsl.SOURCE;

    private PointLightGlsl() {}
}
