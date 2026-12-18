package com.stonebreak.rendering.pipeline;

import com.openmason.engine.rendering.postfx.PostFxSettings;

/**
 * Stonebreak's values for the engine's post stack (OpenMason #127): which effects the settings turn on and how
 * they look. The engine owns the passes ({@code cx_post_*}); the game owns these numbers. Every effect is off in
 * the engine's defaults; {@link #settings} starts from them.
 */
public final class PostLook {

    // Bloom: the glow round light brighter than the display can show (the sun's disc, lava, torch flames at
    // night). Measured on the exposed linear scene, so it follows the day/night exposure.
    static final float BLOOM_THRESHOLD = 1.0f;
    static final float BLOOM_KNEE = 0.6f;
    static final float BLOOM_INTENSITY = 0.06f;
    static final float BLOOM_RADIUS = 0.85f;
    static final float BLOOM_CLAMP = 24f;
    static final int BLOOM_QUALITY = 1;

    // Ambient occlusion: contact shadow in the ambient light where blocks meet, a block's reach, finer than the
    // per-vertex AO the chunk meshes bake (smooth lighting), which it adds to rather than doubles: light, and
    // gone by the detail radius where the baked term carries on alone.
    static final float AO_RADIUS = 1.0f;
    static final float AO_STRENGTH = 0.55f;
    static final float AO_POWER = 1.5f;
    static final float AO_BIAS = 0.12f;
    static final float AO_FADE_START = 32f;
    static final float AO_FADE_END = 64f;
    static final int AO_QUALITY = 1;

    // Anti-aliasing: FXAA at its high preset.
    static final int AA_QUALITY = 2;
    static final float FXAA_SUBPIXEL = 0.75f;

    private PostLook() {
    }

    /** The post stack's settings for these switches, from the engine's {@code defaults} (every effect off). */
    public static PostFxSettings settings(PostFxSettings defaults, boolean bloom, boolean ambientOcclusion,
                                          boolean antiAliasing) {
        PostFxSettings s = defaults.copy();
        s.bloom = bloom;
        s.bloomQuality = BLOOM_QUALITY;
        s.bloomThreshold = BLOOM_THRESHOLD;
        s.bloomKnee = BLOOM_KNEE;
        s.bloomIntensity = BLOOM_INTENSITY;
        s.bloomRadius = BLOOM_RADIUS;
        s.bloomClamp = BLOOM_CLAMP;
        s.ao = ambientOcclusion;
        s.aoQuality = AO_QUALITY;
        s.aoRadius = AO_RADIUS;
        s.aoStrength = AO_STRENGTH;
        s.aoPower = AO_POWER;
        s.aoBias = AO_BIAS;
        s.aoFadeStart = AO_FADE_START;
        s.aoFadeEnd = AO_FADE_END;
        s.aa = antiAliasing ? PostFxSettings.AA_FXAA : PostFxSettings.AA_NONE;
        s.aaQuality = AA_QUALITY;
        s.fxaaSubpixel = FXAA_SUBPIXEL;
        return s;
    }
}
