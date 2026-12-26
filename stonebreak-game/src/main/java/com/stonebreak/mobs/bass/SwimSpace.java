package com.stonebreak.mobs.bass;

import com.stonebreak.world.World;
import org.joml.Vector3dc;

/**
 * The water a fish can be in, as far as its world is loaded. A fish in still water stays in still
 * water ({@code still}): it does not follow a stream over an edge. One already caught in flowing water
 * may use any water to get out of it.
 */
record SwimSpace(World world, boolean still) {

    /** Step between the points {@link #reach} looks at: none skips over a one-block wall. */
    private static final float STEP = 0.5f;
    /** How far up and down a column is followed. */
    private static final int COLUMN = 48;
    /** Where the surface of a source block stands within its cell. */
    private static final double SURFACE_IN_CELL = 0.875;

    /** The water around a fish whose middle is at the point. */
    static SwimSpace around(World world, double x, double y, double z) {
        SwimSpace still = new SwimSpace(world, true);
        return still.open(x, y, z) ? still : new SwimSpace(world, false);
    }

    boolean open(double x, double y, double z) {
        return cell(floor(x), floor(y), floor(z));
    }

    private boolean cell(long x, long y, long z) {
        return world != null && (still ? world.isWaterSourceAt(x, y, z) : world.getWaterLevelAt(x, y, z) >= 0);
    }

    /**
     * How far a square body, {@code halfWidth} each way and never turned (the box it collides with), can
     * go from the point along the unit heading before the water ends, up to {@code max}.
     */
    float reach(double x, double y, double z, float dirX, float dirZ, float halfWidth, float max) {
        float across = halfWidth * (Math.abs(dirX) + Math.abs(dirZ)); // going diagonally, its corners stick out
        double sideX = -dirZ * across;
        double sideZ = dirX * across;
        for (float d = STEP; d < max + STEP; d += STEP) {
            float at = Math.min(d, max);
            double aheadX = x + dirX * at;
            double aheadZ = z + dirZ * at;
            if (!open(aheadX + sideX, y, aheadZ + sideZ) || !open(aheadX - sideX, y, aheadZ - sideZ)) {
                return Math.max(0f, at - STEP);
            }
        }
        return max;
    }

    /** Whether a body as in {@link #reach} could go in a straight line from one point to the other. */
    boolean clear(Vector3dc from, Vector3dc to, float halfWidth) {
        double distance = from.distance(to);
        double level = Math.max(1.0e-6, Math.hypot(to.x() - from.x(), to.z() - from.z()));
        double dirX = (to.x() - from.x()) / level;
        double dirZ = (to.z() - from.z()) / level;
        double across = halfWidth * (Math.abs(dirX) + Math.abs(dirZ));
        for (double d = STEP; d < distance; d += STEP) {
            double t = d / distance;
            double x = from.x() + (to.x() - from.x()) * t;
            double y = from.y() + (to.y() - from.y()) * t;
            double z = from.z() + (to.z() - from.z()) * t;
            if (!open(x - dirZ * across, y, z + dirX * across) || !open(x + dirZ * across, y, z - dirX * across)) {
                return false;
            }
        }
        return open(to.x(), to.y(), to.z());
    }

    /** The height of the water's surface over the point, which must be in the water. */
    double surface(double x, double y, double z) {
        long top = floor(y);
        for (int i = 0; i < COLUMN && cell(floor(x), top + 1, floor(z)); i++) {
            top++;
        }
        return top + SURFACE_IN_CELL;
    }

    /** The height of the bed under the point, which must be in the water. */
    double bed(double x, double y, double z) {
        long bottom = floor(y);
        for (int i = 0; i < COLUMN && cell(floor(x), bottom - 1, floor(z)); i++) {
            bottom--;
        }
        return bottom;
    }

    private static long floor(double v) {
        return (long) Math.floor(v);
    }
}
