package com.stonebreak.rendering.gameWorld.clouds;

import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.stonebreak.world.fastlod.FastLodQuality;
import org.joml.Vector2f;

/**
 * The volumetric clouds' detail levels: like the FastLOD terrain, far cloud is drawn cheaper.
 * {@code clouds_march.frag} picks a level per slab sample from its distance along the ray:
 * <ul>
 *   <li><b>C0</b> (near): the full march.</li>
 *   <li><b>C1</b> (from {@link #start1}): the sun march takes 3 doubled steps over the same reach, and the
 *       skylight takes one probe instead of two.</li>
 *   <li><b>C2</b> (from {@link #start2}): the sun march takes 2 steps over the same reach, view steps are
 *       longer, and once a pixel spans several detail-noise texels the noise's mean stands in for it.</li>
 * </ul>
 * The boundaries come from the player's LOD quality preset ({@link FastLodQuality#blocksPerCell()}), so one
 * setting decides how far terrain and cloud keep their detail. The shader dithers each boundary per pixel
 * and frame, and the temporal pass averages it, so no ring is drawn where a level begins.
 *
 * <p>Dev switches: {@code -Dstonebreak.clouds.lod=false} pushes both boundaries out of reach (the full march
 * everywhere, for A/B timing); {@code -Dstonebreak.clouds.lodDebug=true} tints C1 green and C2 red.
 */
final class CloudLod {

    /** C1 begins this many of the preset's blocks-per-cell out (Medium: 256 blocks). */
    static final int LEVEL1_CELLS = 4;
    /** C2 begins this many (Medium: 512 blocks). */
    static final int LEVEL2_CELLS = 8;
    /** A boundary no ray reaches: the clouds fade out by ~5530 blocks. */
    static final float NEVER = 1e9f;

    private static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("stonebreak.clouds.lod"));
    private static final boolean DEBUG = Boolean.getBoolean("stonebreak.clouds.lodDebug");

    private static final Vector2f STARTS = new Vector2f();

    private CloudLod() {
    }

    /** Ray distance (blocks) where C1 begins, or {@link #NEVER} with the levels off. */
    static float start1(FastLodQuality quality, boolean enabled) {
        return enabled ? LEVEL1_CELLS * quality.blocksPerCell() : NEVER;
    }

    /** Ray distance (blocks) where C2 begins, or {@link #NEVER} with the levels off. */
    static float start2(FastLodQuality quality, boolean enabled) {
        return enabled ? LEVEL2_CELLS * quality.blocksPerCell() : NEVER;
    }

    /** Ray distance where the engine pass's medium quality (C1) begins for {@code quality}. */
    static float medium(FastLodQuality quality) {
        return start1(quality != null ? quality : FastLodQuality.DEFAULT, ENABLED);
    }

    /** Ray distance where the engine pass's low quality (C2) begins for {@code quality}. */
    static float low(FastLodQuality quality) {
        return start2(quality != null ? quality : FastLodQuality.DEFAULT, ENABLED);
    }

    /** Whether the levels are tinted ({@code -Dstonebreak.clouds.lodDebug}). */
    static boolean debug() {
        return DEBUG;
    }

    /**
     * Sets the march's level uniforms on a BOUND shader. {@code detailMean} is the detail noise's
     * {@link CloudNoise#mean}, which C2 uses in place of the noise far out.
     */
    static void applyTo(ShaderProgram shader, FastLodQuality quality, float detailMean) {
        if (quality == null) quality = FastLodQuality.DEFAULT;
        shader.setVec2("u_cloudLod", STARTS.set(start1(quality, ENABLED), start2(quality, ENABLED)));
        shader.setBool("u_cloudLodDebug", DEBUG);
        shader.setFloat("u_detailMean", detailMean);
    }
}
