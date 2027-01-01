package com.stonebreak.world.generation;

import com.stonebreak.abi.GenerationAbi;
import com.stonebreak.abi.Scratch;

/**
 * Which version of the metres -&gt; blocks height curve a DaedalusTGM-Exp (DIFFUSION) world was created with: fixed at
 * creation and saved with the world ({@code WorldData#getHeightCurve}), part of its identity like the seed, the
 * terrain scale and the climate layout. A saved world keeps its curve forever, so cubes generated after an update
 * never meet older cubes at a seam; new worlds get {@link #CURRENT}.
 *
 * <p>Each version is its own world in the TGMPipe handshake ({@code TerrainScale#worldIndex}), so tiles and every
 * cache built from them are kept apart. The numbers of a version at a given terrain scale are libstonebreak's
 * ({@code NativeCubeGenerator.TerrainScalePreset#heightCurve}). Standard (noise) worlds carry the value but ignore it.
 */
public enum HeightCurveVersion {

    /** The original curve: the deep-ocean rate runs right up to the shore (coastal seas 2-5 blocks deep at 1:4) and
     *  the sea bed is clamped at -4 km. Worlds saved before 2026-11-19 (no {@code heightCurve} in world.json). */
    V1,
    /** 2026-11-19: a shelf band (finer metres per block from the shore down to ~-200 m: coastal seas tens of blocks
     *  deep with a visible floor), and the sea bed reaches the trenches. */
    V2;

    /** The curve of worlds saved without one (older saves). */
    public static final HeightCurveVersion LEGACY = of(GenerationAbi.SBG_OLDEST_CURVE);
    /** The curve new worlds get. */
    public static final HeightCurveVersion CURRENT = of(GenerationAbi.SBG_CURRENT_CURVE);

    /** The persisted / handshake number ({@code WorldConfig.curve_version}): 1, 2, ... */
    public int number() {
        return ordinal() + 1;
    }

    /** {@code version}, or {@link #CURRENT} when null (callers that build a new terrain: previews, new worlds). */
    public static HeightCurveVersion orCurrent(HeightCurveVersion version) {
        return version == null ? CURRENT : version;
    }

    /** The version numbered {@code number}; null for an unknown number. */
    public static HeightCurveVersion of(int number) {
        HeightCurveVersion[] all = values();
        return number >= 1 && number <= all.length ? all[number - 1] : null;
    }

    /**
     * A persisted value: the number ({@code 2}) or the constant name ({@code V2}); {@code fallback} when missing or
     * unrecognised (a save written before the field existed reads as {@link #LEGACY}).
     */
    public static HeightCurveVersion parse(String text, HeightCurveVersion fallback) {
        try (Scratch s = Scratch.open()) {
            int number = GenerationAbi.sbg_height_curve_parse(s.of(text));
            return number < 0 ? fallback : of(number);
        }
    }
}
