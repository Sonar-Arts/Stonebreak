package com.stonebreak.world.celestial;

import org.joml.Vector3f;

/**
 * What the renderer made of the sky's light before the engine's sky model did (OpenMason #186): Stonebreak's
 * {@code SunsetFog} (the sea's horizon, the sun's aureole), {@code WeatherEffects.tintSky} and the storm's share in
 * {@code WorldRenderer.resolveLight}, copied as they stood on 2026-12-25. The reference of
 * {@code SkyLightCurvesParityTest}; never edit it.
 */
public final class FrozenSunsetFog {

    private static final Vector3f AUREOLE_TINT = new Vector3f(1.0f, 0.8f, 0.5f);
    private static final float AUREOLE = 0.4f;
    private static final float AUREOLE_WIDTH = 0.25f;
    private static final float SUN_SINK = 0.12f;
    private static final int SEA_LEVEL = com.stonebreak.world.operations.WorldConfiguration.SEA_LEVEL;
    private static final float MAX_GREYING = 0.6f;

    private FrozenSunsetFog() {}

    public static float aureoleWidth(FrozenSkyLight sky) {
        return AUREOLE_WIDTH * (sky != null ? sky.aerosol() : 1f);
    }

    public static Vector3f sunAureole(FrozenSkyLight sky, float clear, float seaHorizon, Vector3f dest) {
        // sky.frag's glow: full until the sun reaches the sea's edge, gone SUN_SINK below it.
        float t = Math.clamp((sky.sunDir().y - seaHorizon + SUN_SINK) / SUN_SINK, 0f, 1f);
        float lit = t * t * (3f - 2f * t);
        return dest.set(AUREOLE_TINT).mul(sky.sunColor()).mul(AUREOLE * lit * clear);
    }

    public static float seaHorizon(float eyeY, float reach) {
        float above = Math.max(eyeY - SEA_LEVEL, 0f);
        return (float) -Math.sin(Math.atan2(above, reach));
    }

    /** {@code WeatherEffects.tintSky}. */
    public static Vector3f tintSky(Vector3f sky, float storminess) {
        float grey = (0.3f * sky.x + 0.55f * sky.y + 0.15f * sky.z) * 0.6f;
        return new Vector3f(sky).lerp(new Vector3f(grey, grey * 1.04f, grey * 1.12f), MAX_GREYING * storminess);
    }

    /** {@code resolveLight}'s distance fog away from any sunset, before the tint. */
    public static Vector3f clearSkyColor(FrozenSkyLight sky) {
        return new Vector3f(sky.clearZenith()).lerp(sky.clearHorizon(), 0.5f);
    }
}
