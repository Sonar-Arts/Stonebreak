package com.stonebreak.frozen;

import java.util.Random;

import com.stonebreak.blocks.BlockType;

import com.stonebreak.world.operations.WorldConfiguration;

/** The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit. */
public final class FrozenRegularTree {

    public static final int LEAF_RADIUS = 3;
    /** Tallest canopy (9 above the base) and its cap, with slack. */
    public static final int MAX_HEIGHT = 13;
    /** Tallest trunk. */
    public static final int MAX_TRUNK = 7;
    private static final long SEED_TAG = 0xA5A5A5A5C3C3C3C3L;

    private enum Variant { ROUND, TALL, COMPACT, BIG_BRANCHED }

    private FrozenRegularTree() {}

    /** Builds the tree into {@code out}, leaves the decay system could never anchor pruned first. */
    public static void place(FrozenTreeBlockSink out, int worldX, int worldY, int worldZ) {
        if (worldY + MAX_HEIGHT >= WorldConfiguration.MAX_Y) return;
        FrozenTreeShapeBuffer buffer = new FrozenTreeShapeBuffer();
        generate(buffer, worldX, worldY, worldZ);
        buffer.flushAnchored(out);
    }

    private static void generate(FrozenTreeBlockSink placer, int worldX, int worldY, int worldZ) {
        Random rng = FrozenTreeRandom.forPosition(worldX, worldY, worldZ, SEED_TAG);

        Variant variant = Variant.values()[rng.nextInt(Variant.values().length)];
        Profile profile = profileFor(variant, rng);

        placeTrunk(placer, worldX, worldY, worldZ, profile.trunkHeight);

        // Lean offset: small horizontal shift of canopy centre, sampled once per tree.
        int leanX = profile.canLean ? rng.nextInt(3) - 1 : 0;
        int leanZ = profile.canLean ? rng.nextInt(3) - 1 : 0;
        int canopyCx = worldX + leanX;
        int canopyCz = worldZ + leanZ;

        placeCanopy(placer, rng, variant, profile, worldX, worldY, worldZ, canopyCx, canopyCz);

        // Inner branches go AFTER the canopy so a few logs stay visible inside the leaves
        // instead of being silently overwritten by leaf placement.
        placeInnerBranches(placer, rng, variant, worldX, worldY, worldZ, profile.trunkHeight);
    }

    private static Profile profileFor(Variant variant, Random rng) {
        return switch (variant) {
            // trunkHeight, canopyBottomOffset, canopyTopOffset, canLean
            case ROUND        -> new Profile(5, 3, 6, false);
            case TALL         -> new Profile(6 + rng.nextInt(2), 4, 9, true);
            case COMPACT      -> new Profile(3 + rng.nextInt(2), 2, 5, false);
            case BIG_BRANCHED -> new Profile(6 + rng.nextInt(2), 3, 8, false);
        };
    }

    private static void placeTrunk(FrozenTreeBlockSink placer, int wx, int wy, int wz, int trunkHeight) {
        for (int dy = 0; dy < trunkHeight; dy++) {
            placer.placeBlock(wx, wy + dy, wz, BlockType.WOOD);
        }
    }

    // --------------------------------------------------------------------------------------
    // Inner branches — short cardinal branches near the top of the trunk, embedded in canopy
    // --------------------------------------------------------------------------------------

    private static void placeInnerBranches(FrozenTreeBlockSink placer, Random rng, Variant variant,
                                           int wx, int wy, int wz, int trunkHeight) {
        switch (variant) {
            case ROUND, COMPACT -> placeShortInnerBranches(placer, rng, wx, wy, wz, trunkHeight, 2);
            case TALL           -> placeShortInnerBranches(placer, rng, wx, wy, wz, trunkHeight, 3);
            case BIG_BRANCHED   -> placeBigBranches(placer, wx, wy, wz, trunkHeight);
        }
    }

    /** Pick {@code count} (≤4) random cardinal directions and place a single log one block out. */
    private static void placeShortInnerBranches(FrozenTreeBlockSink placer, Random rng,
                                                int wx, int wy, int wz,
                                                int trunkHeight, int count) {
        if (trunkHeight < 3) return;
        int branchY = wy + trunkHeight - 2;

        int[] dx = {1, -1, 0, 0};
        int[] dz = {0, 0, 1, -1};
        boolean[] used = new boolean[4];
        int placed = 0;
        while (placed < Math.min(count, 4)) {
            int idx = rng.nextInt(4);
            if (used[idx]) continue;
            used[idx] = true;
            placer.placeBlock(wx + dx[idx], branchY, wz + dz[idx], BlockType.WOOD);
            placed++;
        }
    }

    /** Four-direction arching branches that reach 2 blocks out and rise one block. */
    private static void placeBigBranches(FrozenTreeBlockSink placer, int wx, int wy, int wz,
                                         int trunkHeight) {
        if (trunkHeight < 4) return;
        int branchY = wy + trunkHeight - 3;
        int[] dx = {1, -1, 0, 0};
        int[] dz = {0, 0, 1, -1};

        for (int d = 0; d < 4; d++) {
            // First step: 1 block out, level with branchY.
            placer.placeBlock(wx + dx[d], branchY, wz + dz[d], BlockType.WOOD);
            // Second step: 2 blocks out, raised one block — gives the arch a visible curve.
            placer.placeBlock(wx + 2 * dx[d], branchY + 1, wz + 2 * dz[d], BlockType.WOOD);
        }
    }

    // --------------------------------------------------------------------------------------
    // Canopy
    // --------------------------------------------------------------------------------------

    private static void placeCanopy(FrozenTreeBlockSink placer, Random rng, Variant variant,
                                    Profile profile, int trunkX, int trunkBaseY, int trunkZ,
                                    int canopyCx, int canopyCz) {
        for (int dy = profile.canopyBottomOffset; dy <= profile.canopyTopOffset; dy++) {
            int worldY = trunkBaseY + dy;
            if (worldY >= WorldConfiguration.MAX_Y) continue;

            float t = (profile.canopyTopOffset == profile.canopyBottomOffset) ? 0.5f
                    : (float) (dy - profile.canopyBottomOffset)
                      / (profile.canopyTopOffset - profile.canopyBottomOffset);
            int radius = canopyRadiusFor(variant, t);

            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    int absDx = Math.abs(dx), absDz = Math.abs(dz);

                    // Round off the corners of the bounding square for a softer silhouette.
                    if (absDx == radius && absDz == radius) continue;
                    // For radius 3, also clip the next-to-corner cells so the lobe reads round.
                    if (radius >= 3 && absDx + absDz >= radius + 2) continue;

                    int worldX = canopyCx + dx;
                    int worldZ = canopyCz + dz;

                    // Don't overwrite the trunk itself when the canopy column overlaps it.
                    if (worldX == trunkX && worldZ == trunkZ
                        && worldY < trunkBaseY + profile.trunkHeight) continue;

                    float gap = canopyGapChance(variant, absDx, absDz, radius);
                    if (gap > 0f && rng.nextFloat() < gap) continue;

                    placer.placeBlock(worldX, worldY, worldZ, BlockType.LEAVES);
                }
            }

            // For COMPACT the canopy is so short the top layer otherwise reads flat — drop a
            // single cap leaf above the highest layer for a rounded peak.
            if (variant == Variant.COMPACT && dy == profile.canopyTopOffset) {
                int capY = worldY + 1;
                if (capY < WorldConfiguration.MAX_Y) {
                    placer.placeBlock(canopyCx, capY, canopyCz, BlockType.LEAVES);
                }
            }
        }
    }

    private static int canopyRadiusFor(Variant variant, float t) {
        return switch (variant) {
            case ROUND        -> t < 0.85f ? 2 : 1;
            case TALL         -> t < 0.5f ? 2 : 1;
            case COMPACT      -> t < 0.6f ? 2 : 1;
            case BIG_BRANCHED -> t < 0.25f ? 2 : (t < 0.75f ? 3 : (t < 0.95f ? 2 : 1));
        };
    }

    private static float canopyGapChance(Variant variant, int absDx, int absDz, int radius) {
        boolean onRim = absDx == radius || absDz == radius;
        return switch (variant) {
            case TALL         -> onRim ? 0.20f : 0.0f;
            case COMPACT      -> onRim ? 0.10f : 0.0f;
            case BIG_BRANCHED -> onRim ? 0.18f : 0.0f;
            case ROUND        -> 0.0f;
        };
    }

    /** Per-tree shape profile. canopyBottomOffset/canopyTopOffset are y-offsets from trunk base. */
    private record Profile(int trunkHeight, int canopyBottomOffset, int canopyTopOffset,
                           boolean canLean) {}
}
