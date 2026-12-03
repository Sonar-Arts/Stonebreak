package com.stonebreak.mobs.goose;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Where a descending goose should actually put down: open ground or water, not the top of a tree.
 *
 * <p>A goose lands wherever its flight ends, and over a forest that is a canopy. Standing on leaves
 * it is stranded — the drop to the ground is further than a ground route will take, and a goose
 * does not hop — so it sits up there until the next migration, or lands in a gap between crowns and
 * spends its next takeoff under them. Moving the touchdown a few blocks to a clearing costs nothing
 * and removes both.
 *
 * <p>The question is about block <em>kind</em> (foliage and trunks), which the physics cache does not
 * carry, so this reads the world's blocks: {@link BlockType#isLeaves()} and {@link BlockType#isLog()},
 * the same predicates leaf decay is built on.
 */
final class LandingSite {

    /** How far a landing may be moved to reach open ground, in blocks. */
    static final int SEARCH_RADIUS = 16;
    /** Spacing of the candidate columns; a clearing narrower than this is not a landing site. */
    private static final int SEARCH_STEP = 2;
    /** How far below the goose the surface scan reaches before calling the column unknown. */
    private static final int SCAN_DEPTH = 96;

    private enum Surface { GOOD, TREE, UNKNOWN }

    private LandingSite() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * Finds where to land from {@code from}.
     *
     * @param out set to the centre of the chosen column, at the height of its surface
     * @return false when the column below is already a fine place to land (or cannot be judged), and
     *         no move is needed; true when {@code out} names a better column nearby
     */
    static boolean find(World world, Vector3dc from, Vector3d out) {
        if (world == null) {
            return false;
        }
        long baseX = (long) Math.floor(from.x());
        long baseZ = (long) Math.floor(from.z());
        long topY = (long) Math.floor(from.y());

        if (surface(world, baseX, topY, baseZ, out) != Surface.TREE) {
            return false; // land where it is: open ground, water, or a column it cannot see into
        }

        // Rings outward, nearest first, so the move is as short as it can be.
        for (int ring = SEARCH_STEP; ring <= SEARCH_RADIUS; ring += SEARCH_STEP) {
            double bestDistance = Double.MAX_VALUE;
            double bestX = 0, bestY = 0, bestZ = 0;
            for (int dx = -ring; dx <= ring; dx += SEARCH_STEP) {
                for (int dz = -ring; dz <= ring; dz += SEARCH_STEP) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) {
                        continue; // only this ring's perimeter; the inside was tried already
                    }
                    if (surface(world, baseX + dx, topY, baseZ + dz, out) != Surface.GOOD) {
                        continue;
                    }
                    double distance = dx * dx + dz * dz;
                    if (distance < bestDistance) {
                        bestDistance = distance;
                        bestX = out.x;
                        bestY = out.y;
                        bestZ = out.z;
                    }
                }
            }
            if (bestDistance < Double.MAX_VALUE) {
                out.set(bestX, bestY, bestZ);
                return true;
            }
        }
        return false; // forest as far as it can see: land in it rather than hover forever
    }

    /**
     * What the first thing below the goose is in one column, scanning down: open ground, water, or a
     * tree. Plants, snow layers and other non-solid cover are looked through to what they stand on.
     */
    private static Surface surface(World world, long x, long fromY, long z, Vector3d out) {
        for (long y = fromY; y > fromY - SCAN_DEPTH; y--) {
            BlockType block = world.getBlockAt(x, y, z);
            if (block == null) {
                return Surface.UNKNOWN;
            }
            if (block.isAir()) {
                continue;
            }
            if (block.isLeaves() || block.isLog()) {
                return Surface.TREE;
            }
            if (block == BlockType.WATER || block.isSolid()) {
                out.set(x + 0.5, y + 1.0, z + 0.5);
                return Surface.GOOD;
            }
            // Tall grass, flowers, snow layers: keep looking for what holds them up.
        }
        return Surface.UNKNOWN;
    }
}
