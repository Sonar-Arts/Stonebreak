package com.stonebreak.rendering.lighting;

/**
 * The Glint cantrip's orb of light: a soft warm white that breathes slowly (no fire flicker), scaled by how bright
 * the orb shines (it rises after the cast and dims over its last seconds, {@code LightOrb#shownBrightness}).
 */
public final class LightOrbLight {

    /**
     * At full brightness: whiter and half again as strong as a torch, so its light carries further out toward the
     * shared reach ({@link PointLightGlsl#RADIUS}) before fading; breathing over a long, shallow loop.
     */
    static final LightProfile FULL = new LightProfile(1.00f, 0.93f, 0.80f, 1.55f, 2.6f, 0.92f);

    private LightOrbLight() {}

    /** {@link #FULL} at {@code brightness} (0..1) of its radiance. */
    static LightProfile profile(float brightness) {
        float b = Math.clamp(brightness, 0f, 1f);
        return new LightProfile(FULL.red(), FULL.green(), FULL.blue(), FULL.peak() * b, FULL.period(), FULL.floor());
    }
}
