package com.stonebreak.rendering.gameWorld.fog;

import com.stonebreak.rendering.lighting.SkyLight;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Vector3f;

/**
 * The golden hour's shapes the distance fog needs, from this frame's sky: the land fades into the gold on the
 * sun's side of the sky and into dusk where the gold has drawn back, takes the Earth's shadow opposite the sun
 * and the sun's aureole toward it, each as the sky draws them. The fog itself is the engine's
 * ({@code /shaders/atmosphere/fog.glsl}); {@link AtmosphereFog} hands it these once a frame.
 */
public final class SunsetFog {

    /** The sky's glow round the sun (sky.frag getSunContribution): its tint over sunlight, and strength. */
    private static final Vector3f AUREOLE_TINT = new Vector3f(1.0f, 0.8f, 0.5f);
    private static final float AUREOLE = 0.4f;
    /** Its width (1 − cos of the angle from the sun) with a clear day's aerosol; sky.frag AUREOLE_WIDTH. */
    private static final float AUREOLE_WIDTH = 0.25f;
    /** sky.frag SUN_SINK: how far below the sea's edge the sun takes to fade out. */
    private static final float SUN_SINK = 0.12f;

    private SunsetFog() {}

    /**
     * How wide the sky's glow round the sun is (1 − cos of the angle from it): broader in the
     * hazier evening air, tighter at dawn ({@link SkyLight#aerosol()}). sky.frag mirrors it.
     */
    public static float aureoleWidth(SkyLight sky) {
        return AUREOLE_WIDTH * (sky != null ? sky.aerosol() : 1f);
    }

    /**
     * The sky's glow round the sun, into {@code dest}: what the land toward the sun
     * fades into. {@code clear} (0..1) dims it under overcast, which hides the sun.
     * {@code seaHorizon} is the sea's edge from the eye ({@link #seaHorizon}).
     */
    public static Vector3f sunAureole(SkyLight sky, float clear, float seaHorizon, Vector3f dest) {
        // sky.frag's glow: full until the sun reaches the sea's edge, gone SUN_SINK below it.
        float t = Math.clamp((sky.sunDir().y - seaHorizon + SUN_SINK) / SUN_SINK, 0f, 1f);
        float lit = t * t * (3f - 2f * t);
        return dest.set(AUREOLE_TINT).mul(sky.sunColor()).mul(AUREOLE * lit * clear);
    }

    /**
     * The sea's edge as seen from {@code eyeY}, as the sine of its elevation (0 or below):
     * the sea is drawn out to {@code reach} blocks, so from above it its edge dips under
     * eye level. The sun sets there, not on the eye-level horizon.
     */
    public static float seaHorizon(float eyeY, float reach) {
        float above = Math.max(eyeY - WorldConfiguration.SEA_LEVEL, 0f);
        return (float) -Math.sin(Math.atan2(above, reach));
    }
}
