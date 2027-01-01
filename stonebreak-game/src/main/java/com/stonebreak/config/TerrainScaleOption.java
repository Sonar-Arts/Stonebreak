package com.stonebreak.config;

import com.stonebreak.abi.OptionsAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset;

/**
 * How the game names a world's terrain scale ({@link TerrainScalePreset}, chosen at world creation, saved in the
 * world's {@code WorldData}): the label the UI shows ({@code 1:4}, {@code 1:2}, {@code 1:1}) and the spellings dev hooks and
 * commands accept.
 */
public final class TerrainScaleOption {

    private TerrainScaleOption() {
    }

    /** The preset new worlds get unless the player picks another (1:4 until 1:2 has been looked at). */
    public static final TerrainScalePreset DEFAULT = TerrainScalePreset.values()[OptionsAbi.SBG_DEFAULT_TERRAIN_SCALE];

    /** {@code "1:4"} / {@code "1:2"} / {@code "1:1"}. */
    public static String label(TerrainScalePreset scale) {
        return name(scale, 0);
    }

    /** A longer description for menus and logs. */
    public static String describe(TerrainScalePreset scale) {
        return name(scale, 1);
    }

    private static String name(TerrainScalePreset scale, int described) {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> OptionsAbi.sbg_terrain_scale_name((scale == null ? DEFAULT : scale).ordinal(), described, out, cap));
        }
    }

    /**
     * {@code 1:4}, {@code 1:2}, {@code 1:1}, {@code 4}, {@code 2}, {@code 1}, or a preset name ({@code ONE_TO_TWO});
     * null for anything else
     * (including null/blank).
     */
    public static TerrainScalePreset parse(String text) {
        if (text == null) {
            return null;
        }
        try (Scratch s = Scratch.open()) {
            int scale = OptionsAbi.sbg_terrain_scale_parse(s.of(text));
            return scale < 0 ? null : TerrainScalePreset.values()[scale];
        }
    }

    /** The preset after {@code scale}, wrapping (for a single cycling control). */
    public static TerrainScalePreset next(TerrainScalePreset scale) {
        return TerrainScalePreset.values()[OptionsAbi.sbg_terrain_scale_next((scale == null ? DEFAULT : scale).ordinal())];
    }
}
