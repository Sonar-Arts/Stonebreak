package com.stonebreak.world.generation.trees;

import java.util.Random;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.world.operations.WorldConfiguration;

/**
 * Pine shape generator, grown from saplings: a straight trunk in stacked rings of needles that narrow to a point, in one
 * of four silhouettes picked per world position.
 *
 * <p>Mirrors the native generator's {@code pineTree} (native/src/features.cpp) cell for cell: same random stream (same
 * tag, same draw order), so a grown sapling has the worldgen tree's shape. Pinned by a golden both sides check
 * ({@code TreeShapeGoldenTest}, native {@code shade_test}).
 */
public final class PineTree {

    public static final int LEAF_RADIUS = 2;
    /** Tallest trunk. */
    public static final int MAX_TRUNK = 11;
    /** Tallest trunk plus the needles that close the point above it. */
    public static final int MAX_HEIGHT = MAX_TRUNK + 2;
    private static final long SEED_TAG = 0xC0FFEEC0FFEEC0FFL;

    /** Order matters: the variant is picked by ordinal, as the native side does. */
    private enum Variant { CLASSIC, SLENDER, BUSHY, WISPY }

    private PineTree() {}

    /** Builds the tree into {@code out}, leaves the decay system could never anchor pruned first. */
    public static void place(TreeBlockSink out, int worldX, int worldY, int worldZ) {
        if (worldY + MAX_HEIGHT >= WorldConfiguration.MAX_Y) return;
        TreeShapeBuffer buffer = new TreeShapeBuffer();
        generate(buffer, worldX, worldY, worldZ);
        buffer.flushAnchored(out);
    }

    private static void generate(TreeBlockSink out, int wx, int wy, int wz) {
        Random rng = TreeRandom.forPosition(wx, wy, wz, SEED_TAG);
        Variant variant = Variant.values()[rng.nextInt(Variant.values().length)];
        int trunk = switch (variant) {
            case CLASSIC -> 7 + rng.nextInt(2);
            case SLENDER -> 9 + rng.nextInt(3);
            case BUSHY   -> 6 + rng.nextInt(2);
            case WISPY   -> 8 + rng.nextInt(3);
        };
        int foliageStart = switch (variant) {
            case CLASSIC, BUSHY -> 2;
            case SLENDER -> 4;
            case WISPY   -> 3;
        };
        for (int dy = 0; dy < trunk; dy++) {
            out.placeBlock(wx, wy + dy, wz, BlockType.PINE);
        }
        int total = trunk + 2;
        int layers = total - foliageStart;
        for (int i = 0; i < layers; i++) {
            int dy = foliageStart + i;
            placeRing(out, rng, variant, wx, wy + dy, wz, radiusAt(variant, i, layers), dy < trunk);
        }
        out.placeBlock(wx, wy + total, wz, BlockType.PINE_LEAVES);
    }

    /** Needle radius of layer {@code i} of {@code layers}, lowest first; 0 = the centre column only. */
    private static int radiusAt(Variant variant, int i, int layers) {
        float t = i / (float) (layers - 1);
        int r = switch (variant) {
            case SLENDER -> i >= layers - 2 ? 0 : (i & 1) == 0 ? 1 : 2;
            case BUSHY   -> t < 0.75f ? 2 : t < 0.95f ? 1 : 0;
            case WISPY   -> t < 0.35f ? 2 : t < 0.85f ? 1 : 0;
            case CLASSIC -> t < 0.30f ? 2 : t < 0.85f ? 1 : 0;
        };
        // Every other wide layer is pinched in, which gives the tiers their steps.
        boolean pinch = (variant == Variant.CLASSIC || variant == Variant.WISPY) && (i & 1) == 1 && r > 1;
        return pinch ? r - 1 : r;
    }

    private static void placeRing(TreeBlockSink out, Random rng, Variant variant, int wx, int y, int wz, int r,
                                  boolean trunkAtCenter) {
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                int adx = Math.abs(dx);
                int adz = Math.abs(dz);
                if (r > 0 && adx == r && adz == r) continue; // rounded corners
                if (dx == 0 && dz == 0 && trunkAtCenter) continue;
                float gap = gapChance(variant, adx, adz, r);
                if (gap > 0f && rng.nextFloat() < gap) continue;
                out.placeBlock(wx + dx, y, wz + dz, BlockType.PINE_LEAVES);
            }
        }
    }

    private static float gapChance(Variant variant, int adx, int adz, int r) {
        if (r == 0) return 0f;
        return switch (variant) {
            case WISPY   -> adx + adz >= r + 1 ? 0.45f : 0.10f;
            case CLASSIC -> adx == r || adz == r ? 0.18f : 0f;
            case SLENDER -> adx + adz >= r + 1 ? 0.30f : 0f;
            case BUSHY   -> adx == r && adz == r - 1 ? 0.15f : 0f;
        };
    }
}
