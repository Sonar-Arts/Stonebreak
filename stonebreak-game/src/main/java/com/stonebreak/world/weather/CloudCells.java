package com.stonebreak.world.weather;

import com.stonebreak.abi.WeatherAbi;

import java.lang.foreign.ValueLayout;

/**
 * The cells of a stratocumulus deck ({@link Inversion}): noise baked once by libstonebreak, 1 at a cell's heart, falling to 0 where it meets its
 * neighbours. The cells shape the deck's tops and open holes in it, and rain, shadows and lightning read the same bytes as the GPU, which gets
 * {@link #texels} as a texture ({@code cloudCellAt} in cloud_field.glsl).
 */
public final class CloudCells {

    /** Texels per side of the baked tile. */
    public static final int SIZE = WeatherAbi.SBG_CLOUD_CELLS;
    /** Blocks one tile spans. It divides the cloud map's period, so cells do not jump when the cloud offset wraps. */
    public static final int TILE_BLOCKS = SIZE * WeatherAbi.SBG_CLOUD_CELLS_TEXEL;

    private CloudCells() {}

    /** A copy of the baked tile, x fastest, one byte per texel. */
    public static byte[] texels() {
        return WeatherAbi.sbg_cloud_cells().reinterpret((long) SIZE * SIZE).toArray(ValueLayout.JAVA_BYTE);
    }

    /** The cell noise at a cloud-space position, 0..1. */
    static float sample(double cloudX, double cloudZ) {
        return WeatherAbi.sbg_cloud_cell(cloudX, cloudZ);
    }
}
