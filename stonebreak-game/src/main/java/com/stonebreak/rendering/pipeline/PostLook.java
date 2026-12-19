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

    // Anti-aliasing: FXAA and SMAA at their high presets; TAA with the Catmull-Rom history.
    static final int AA_QUALITY = 2;
    static final float FXAA_SUBPIXEL = 0.75f;
    // TAA keeps 90% of a still pixel's history each frame (about ten frames of supersampling).
    static final float TAA_FEEDBACK = 0.9f;
    // The first-person layer (arms, held item) is drawn into a depth slab at 0.10-0.15 blocks (FirstPersonView:
    // the world near plane x 1.5); it moves with the camera, so TAA reads its history where it was on screen
    // instead of reprojecting it as world. No world surface comes that close (the near plane is 0.1, collision
    // keeps the eye farther from walls).
    static final float TAA_NEAR = 0.2f;

    private PostLook() {
    }

    /**
     * The post stack's settings for these switches, from the engine's {@code defaults} (every effect off):
     * {@code antiAliasing} one of {@code Settings.ANTI_ALIASING_MODES} (off, fxaa, smaa, taa), {@code toneMapping}
     * one of {@code Settings.TONE_MAPPINGS} (aces, agx).
     */
    public static PostFxSettings settings(PostFxSettings defaults, boolean bloom, boolean ambientOcclusion,
                                          String antiAliasing, String toneMapping) {
        PostFxSettings s = defaults.copy();
        s.tonemapper = toneMapper(toneMapping);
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
        s.aa = switch (antiAliasing == null ? "off" : antiAliasing) {
            case "fxaa" -> PostFxSettings.AA_FXAA;
            case "smaa" -> PostFxSettings.AA_SMAA;
            case "taa" -> PostFxSettings.AA_TAA;
            default -> PostFxSettings.AA_NONE;
        };
        s.aaQuality = AA_QUALITY;
        s.fxaaSubpixel = FXAA_SUBPIXEL;
        s.taaFeedback = TAA_FEEDBACK;
        s.taaNear = TAA_NEAR;
        return s;
    }

    /** The engine's tone curve for a {@code Settings.TONE_MAPPINGS} name (ACES unless "agx"). */
    public static int toneMapper(String toneMapping) {
        return "agx".equals(toneMapping) ? PostFxSettings.TONEMAPPER_AGX : PostFxSettings.TONEMAPPER_ACES;
    }
}
