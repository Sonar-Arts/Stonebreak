package com.stonebreak.world.generation.trees;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.world.operations.WorldConfiguration;

/**
 * The Shade's dry oak: a gnarled "haunted" tree. A trunk that kinks sideways as it climbs over a few buttress roots,
 * two to four crooked limbs that wander out from its upper third (rising first, then running level and drooping a
 * block at the ends), some with a forked twig, a short crooked leader on top, every branch sleeved in dry leaves and
 * ragged clumps on the tips - leafy along the limbs, but no closed canopy.
 *
 * <p>Mirrored cell for cell by the native generator's {@code dryOakTree} (native/src/features.cpp): same random stream
 * (same tag, same draw order), same direction table, so a grown sapling has the worldgen tree's shape. Pinned by a
 * golden both sides check ({@code DryOakTreeTest}, native {@code shade_test checkDryOakGolden}).
 */
public final class DryOakTree {

    /** Horizontal reach from the trunk column: limbs stay within 6, a leaf clump adds 1. */
    public static final int REACH = 7;
    public static final int MAX_HEIGHT = 13;
    /** Highest cell above the base (leaf tufts); branches stop one below. */
    static final int TOP = 12;
    private static final long SEED_TAG = 0xD2A0A4E7B16C0F5EL;

    private static final int[] DX = {1, 0, -1, 0};
    private static final int[] DZ = {0, 1, 0, -1};
    /** cos(k * 22.5 deg); sin(k) = COS[(k + 12) & 15]. Literal so Java and C++ add identical doubles. */
    private static final double[] COS = {
        1.0, 0.9238795325112867, 0.7071067811865476, 0.3826834323650898,
        0.0, -0.3826834323650898, -0.7071067811865476, -0.9238795325112867,
        -1.0, -0.9238795325112867, -0.7071067811865476, -0.3826834323650898,
        0.0, 0.3826834323650898, 0.7071067811865476, 0.9238795325112867};

    private DryOakTree() {}

    /** Builds the tree into {@code out}, leaves the decay system could never anchor pruned first. */
    public static void place(TreeBlockSink out, int worldX, int worldY, int worldZ) {
        if (worldY + MAX_HEIGHT >= WorldConfiguration.MAX_Y) return;
        TreeShapeBuffer buffer = new TreeShapeBuffer();
        new Shape(TreeRandom.forPosition(worldX, worldY, worldZ, SEED_TAG)).build()
            .forEach((c, type) -> buffer.placeBlock(worldX + c.x(), worldY + c.y(), worldZ + c.z(), type));
        buffer.flushAnchored(out);
    }

    /** One tree's cells relative to its base; a log overwrites a leaf, a leaf never a log. */
    private static final class Shape {
        private final Random rng;
        private final Map<Cell, BlockType> cells = new LinkedHashMap<>();
        private int reach;

        Shape(Random rng) {
            this.rng = rng;
        }

        Map<Cell, BlockType> build() {
            boolean big = rng.nextInt(3) != 0;
            int trunkH = big ? 6 + rng.nextInt(2) : 4 + rng.nextInt(2);
            reach = big ? 6 : 4;

            // Trunk: kinks one block sideways now and then (within the 3x3 around the base), turning as it goes.
            int[] tx = new int[trunkH];
            int[] tz = new int[trunkH];
            int cx = 0;
            int cz = 0;
            int d = rng.nextInt(4);
            for (int dy = 0; dy < trunkH; dy++) {
                log(cx, dy, cz);
                if (dy >= 2 && dy < trunkH - 1 && rng.nextFloat() < 0.4f) {
                    int nx = cx + DX[d];
                    int nz = cz + DZ[d];
                    if (Math.abs(nx) <= 1 && Math.abs(nz) <= 1) {
                        cx = nx;
                        cz = nz;
                        log(cx, dy, cz);
                    }
                    d = (d + (rng.nextInt(2) == 0 ? 1 : 3)) & 3;
                }
                tx[dy] = cx;
                tz[dy] = cz;
            }

            // Root flare: a few buttresses beside the base, now and then creeping out a second block.
            for (int r = 0; r < 4; r++) {
                if (rng.nextFloat() < (big ? 0.6f : 0.3f)) {
                    log(DX[r], 0, DZ[r]);
                    if (big && rng.nextFloat() < 0.3f) log(2 * DX[r], 0, 2 * DZ[r]);
                }
            }

            // Limbs, spread round the trunk from its upper third.
            int limbs = big ? 3 + rng.nextInt(2) : 2 + rng.nextInt(2);
            int dir0 = rng.nextInt(16);
            for (int i = 0; i < limbs; i++) {
                int dir = (dir0 + i * 16 / limbs + rng.nextInt(3) - 1) & 15;
                int sy = trunkH - 1 - rng.nextInt(big ? 3 : 2);
                int len = big ? 4 + rng.nextInt(2) : 3 + rng.nextInt(2);
                branch(tx[sy], sy, tz[sy], dir, len, Kind.LIMB);
            }
            int top = trunkH - 1;
            int[] tip = branch(tx[top], top, tz[top], rng.nextInt(16), big ? 2 : 1, Kind.LEADER);

            // Never fully bare: a sapling should still read as a living (if haunted) tree.
            if (!cells.containsValue(BlockType.DRY_OAK_LEAVES)) {
                leaf(tip[0], tip[1] + 1, tip[2]);
                for (int k = 0; k < 4 && !cells.containsValue(BlockType.DRY_OAK_LEAVES); k++) {
                    leaf(tip[0] + DX[k], tip[1], tip[2] + DZ[k]);
                }
            }
            return cells;
        }

        private enum Kind { LIMB, TWIG, LEADER }

        /**
         * A crooked branch walked a block at a time, leaves along it; returns its tip. Limbs and twigs rise over their
         * first half, run level after, and droop a block at the end.
         */
        private int[] branch(int x0, int y0, int z0, int dir, int len, Kind kind) {
            double px = x0 + 0.5;
            double pz = z0 + 0.5;
            int cx = x0;
            int cy = y0;
            int cz = z0;
            boolean drooped = false;
            for (int s = 0; s < len; s++) {
                dir = (dir + rng.nextInt(3) - 1) & 15;
                int rise;
                if (kind == Kind.LEADER) {
                    rise = 1;
                } else if (s == len - 1) {
                    rise = -1;
                } else if (s < (len + 1) / 2) {
                    rise = rng.nextFloat() < 0.55f ? 1 : 0;
                } else {
                    rise = rng.nextFloat() < 0.15f ? 1 : 0;
                }
                int nx = cx;
                int nz = cz;
                if (kind != Kind.LEADER || rng.nextFloat() < 0.4f) {
                    px += COS[dir];
                    pz += COS[(dir + 12) & 15];
                    nx = (int) Math.floor(px);
                    nz = (int) Math.floor(pz);
                }
                if (Math.abs(nx) > reach || Math.abs(nz) > reach) break;
                int ny = Math.max(2, Math.min(TOP - 1, cy + rise));
                drooped = ny < cy;
                connect(cx, cy, cz, nx, ny, nz);
                cx = nx;
                cy = ny;
                cz = nz;
                if (kind == Kind.LIMB && s == len / 2 && rng.nextFloat() < 0.4f) {
                    int side = rng.nextInt(2) == 0 ? 1 : -1;
                    int twigDir = (dir + side * (2 + rng.nextInt(2))) & 15;
                    branch(cx, cy, cz, twigDir, 2, Kind.TWIG);
                }
            }
            // cut short by the reach (or lying low): the tip still hangs a block
            if (kind != Kind.LEADER && !drooped && cy > 2) {
                branchLog(cx, --cy, cz);
            }
            tuft(cx, cy, cz);
            return new int[] {cx, cy, cz};
        }

        /** Branch logs along the axis steps between two cells: climbing first when rising, else across first. */
        private void connect(int x, int y, int z, int nx, int ny, int nz) {
            if (ny > y) {
                while (y != ny) branchLog(x, y += 1, z);
            }
            while (x != nx) branchLog(x += Integer.signum(nx - x), y, z);
            while (z != nz) branchLog(x, y, z += Integer.signum(nz - z));
            while (y != ny) branchLog(x, y += Integer.signum(ny - y), z);
        }

        /** A branch log in a loose sleeve of leaves: mostly on top, some at the sides, now and then one hanging. */
        private void branchLog(int x, int y, int z) {
            log(x, y, z);
            if (rng.nextFloat() < 0.75f) leaf(x, y + 1, z);
            for (int k = 0; k < 4; k++) {
                if (rng.nextFloat() < 0.4f) leaf(x + DX[k], y, z + DZ[k]);
            }
            if (rng.nextFloat() < 0.2f) leaf(x, y - 1, z);
        }

        /**
         * A ragged clump of dry leaves on a branch tip: above it, round it, and some diagonals and upper sides - each
         * of those only beside a side leaf, so every leaf stays anchored to the tip's log.
         */
        private void tuft(int x, int y, int z) {
            if (rng.nextFloat() < 0.9f) leaf(x, y + 1, z);
            boolean[] side = new boolean[4];
            for (int k = 0; k < 4; k++) {
                side[k] = rng.nextFloat() < 0.8f;
                if (side[k]) leaf(x + DX[k], y, z + DZ[k]);
            }
            for (int k = 0; k < 4; k++) {
                int n = (k + 1) & 3;
                if (rng.nextFloat() < 0.55f && side[k]) leaf(x + DX[k] + DX[n], y, z + DZ[k] + DZ[n]);
            }
            for (int k = 0; k < 4; k++) {
                if (rng.nextFloat() < 0.55f && side[k]) leaf(x + DX[k], y + 1, z + DZ[k]);
            }
        }

        private void log(int x, int y, int z) {
            cells.put(new Cell(x, y, z), BlockType.DRY_OAK_LOG);
        }

        private void leaf(int x, int y, int z) {
            if (y > TOP || Math.abs(x) > REACH || Math.abs(z) > REACH) return;
            cells.putIfAbsent(new Cell(x, y, z), BlockType.DRY_OAK_LEAVES);
        }
    }

    private record Cell(int x, int y, int z) {
    }
}
