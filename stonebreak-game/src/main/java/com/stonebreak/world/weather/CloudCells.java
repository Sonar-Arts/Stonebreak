package com.stonebreak.world.weather;

import java.util.Arrays;

/**
 * The cells of a stratocumulus deck: inverted Worley noise, 1 at a cell's heart, falling
 * to 0 where it meets its neighbours. A deck capped by an inversion cools from its top, so
 * it turns over in cells about as wide as it is deep ({@link Inversion}).
 *
 * <p>The cells shape the deck's tops and open holes in it, and rain, cloud shadows and
 * lightning have to agree with the drawn cloud about both. So the noise is baked once
 * into bytes, and both sides read those same bytes: the CPU through {@link #sample}, and the
 * GPU through the texture made from {@link #texels} ({@code cloudCellAt} in
 * cloud_field.glsl), with the same repeat and bilinear filter. {@link CloudField#raw} does
 * the same for the cloud map. The noise is the same in every world; it rides the wind with
 * the clouds, because it is read in cloud space.</p>
 */
public final class CloudCells {

    /** Texels per side of the baked tile, and the blocks one texel spans. */
    public static final int SIZE = 512;
    public static final int TEXEL_BLOCKS = 3;
    /** Blocks one tile spans. It divides the cloud map's period, so cells do not jump when the cloud offset wraps. */
    public static final int TILE_BLOCKS = SIZE * TEXEL_BLOCKS;
    /** Cells along a side of the tile: each is 48 blocks across, four texels of the far site cache. */
    static final int CELLS = 32;
    public static final float CELL_BLOCKS = TILE_BLOCKS / (float) CELLS;
    /** How far a cell's heart may stray from its lattice point, as a share of the spacing. Less than 1 keeps the cells alike in size. */
    private static final float JITTER = 0.85f;
    /** Share of texels clipped at each end when the noise is stretched to the byte range. */
    private static final float CLIP = 0.01f;

    /** Cell noise of an average spot, for columns resolved without a position. */
    static final float AVERAGE = 0.5f;

    private static final byte[] TEXELS = bake();

    private CloudCells() {}

    /** The baked tile, x fastest, one byte per texel. Shared: do not modify. */
    public static byte[] texels() {
        return TEXELS;
    }

    /**
     * The cell noise at a cloud-space position, 0..1. Mirrored by {@code cloudCellAt} in
     * cloud_field.glsl: GL_REPEAT, bilinear between texel centres.
     */
    public static float sample(double cloudX, double cloudZ) {
        double u = cloudX / TEXEL_BLOCKS - 0.5, v = cloudZ / TEXEL_BLOCKS - 0.5;
        long i = (long) Math.floor(u), j = (long) Math.floor(v);
        float fu = (float) (u - i), fv = (float) (v - j);
        float low = at(i, j) + (at(i + 1, j) - at(i, j)) * fu;
        float high = at(i, j + 1) + (at(i + 1, j + 1) - at(i, j + 1)) * fu;
        return (low + (high - low) * fv) / 255f;
    }

    private static int at(long i, long j) {
        return TEXELS[Math.floorMod(j, SIZE) * SIZE + Math.floorMod(i, SIZE)] & 0xFF;
    }

    private static byte[] bake() {
        float[] values = new float[SIZE * SIZE];
        for (int j = 0; j < SIZE; j++) {
            for (int i = 0; i < SIZE; i++) {
                values[j * SIZE + i] = dome((i + 0.5f) * CELLS / SIZE, (j + 0.5f) * CELLS / SIZE);
            }
        }
        float[] sorted = values.clone();
        Arrays.sort(sorted);
        float lo = sorted[(int) (CLIP * (sorted.length - 1))], hi = sorted[(int) ((1f - CLIP) * (sorted.length - 1))];
        byte[] out = new byte[values.length];
        for (int k = 0; k < values.length; k++) {
            out[k] = (byte) Math.round(Math.clamp((values[k] - lo) / (hi - lo), 0f, 1f) * 255f);
        }
        return out;
    }

    /**
     * Inverted squared distance to the nearest heart, in cell units. Squaring rounds the
     * tops into domes, where the plain distance would come to a point over each heart.
     */
    private static float dome(float x, float z) {
        int cx = (int) Math.floor(x), cz = (int) Math.floor(z);
        float best = Float.MAX_VALUE;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                int h = hash(Math.floorMod(cx + dx, CELLS), Math.floorMod(cz + dz, CELLS));
                float px = cx + dx + 0.5f + JITTER * (unit(h) - 0.5f) - x;
                float pz = cz + dz + 0.5f + JITTER * (unit(h * 0x27D4EB2F) - 0.5f) - z;
                best = Math.min(best, px * px + pz * pz);
            }
        }
        return 1f - best;
    }

    private static int hash(int x, int z) {
        int h = x * 0x8DA6B343 ^ z * 0xD8163841;
        h ^= h >>> 15;
        h *= 0x2C1B3C6D;
        h ^= h >>> 12;
        h *= 0x297A2D39;
        return h ^ (h >>> 15);
    }

    /** A hash's top 24 bits as a float in [0, 1). */
    private static float unit(int h) {
        return (h >>> 8) * (1f / (1 << 24));
    }
}
