package com.stonebreak.mobs.vulture;

import com.stonebreak.mobs.entities.ai.nav.GroundProbe;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Where a vulture throws an intruder off its peak: out over the lowest dry ground about its nest, and
 * how far a body let go of here would fall.
 */
final class EvictionCourse {

    private static final int DIRECTIONS = 16;
    /** The ground is looked for down to this far below where it is looked from. */
    private static final double MAX_DEPTH = 160.0;
    /** Out there it looks from this high over the nest, so a higher peak counts as ground, not as a hole. */
    private static final double LOOK_FROM_ABOVE = 32.0;
    /** One {@link GroundProbe#groundLevel} looks a little over this far down. */
    private static final double PROBE_STEP = 14.0;

    /** Already past half the way out, it only turns this far aside (as a cosine), not back over the nest. */
    private static final double ONWARD = 0.5;

    private EvictionCourse() {
    }

    /**
     * The point {@code range} out from {@code perch} that has the lowest dry ground under it, where the
     * world is known. Ties (ground out of reach all round) go to the way {@code from} already lies from
     * the nest, and so does it all when no point will do.
     */
    static Vector3d outward(World world, Vector3dc perch, Vector3dc from, double range, Vector3d out) {
        double awayX = from.x() - perch.x();
        double awayZ = from.z() - perch.z();
        double awayLength = Math.hypot(awayX, awayZ);
        boolean onward = awayLength > range / 2;
        if (awayLength < 1e-3) {
            awayX = 1.0;
            awayZ = 0.0;
        } else {
            awayX /= awayLength;
            awayZ /= awayLength;
        }
        double bestGround = Double.POSITIVE_INFINITY;
        double bestAlign = Double.NEGATIVE_INFINITY;
        double bestX = awayX;
        double bestZ = awayZ;
        for (int i = 0; i < DIRECTIONS; i++) {
            double angle = Math.PI * 2.0 * i / DIRECTIONS;
            double dx = Math.cos(angle);
            double dz = Math.sin(angle);
            double align = dx * awayX + dz * awayZ;
            double x = perch.x() + dx * range;
            double z = perch.z() + dz * range;
            if ((onward && align < ONWARD) || !isKnown(world, x, perch.y() + LOOK_FROM_ABOVE, z)) {
                continue;
            }
            double ground = groundBelow(world, x, perch.y() + LOOK_FROM_ABOVE, z);
            if (isWater(world, x, ground, z)) {
                continue; // a soft landing
            }
            if (ground < bestGround || (ground == bestGround && align > bestAlign)) {
                bestGround = ground;
                bestAlign = align;
                bestX = dx;
                bestZ = dz;
            }
        }
        return out.set(perch.x() + bestX * range, perch.y(), perch.z() + bestZ * range);
    }

    private static boolean isKnown(World world, double x, double y, double z) {
        return world == null || world.mode() == null || world.mode() == World.Mode.DETACHED
                || world.isKnown((long) Math.floor(x), (long) Math.floor(y), (long) Math.floor(z));
    }

    /**
     * The top of the ground under (x, z) below {@code y}, or {@link Double#NEGATIVE_INFINITY} when there
     * is none within {@link #MAX_DEPTH} (or the column is not loaded).
     */
    static double groundBelow(World world, double x, double y, double z) {
        for (double from = y; from >= y - MAX_DEPTH; from -= PROBE_STEP) {
            double ground = GroundProbe.groundLevel(world, x, z, from);
            if (ground != Double.NEGATIVE_INFINITY && ground <= y) {
                return ground;
            }
        }
        return Double.NEGATIVE_INFINITY;
    }

    /** Whether water stands on the ground at {@code ground} under (x, z). */
    static boolean isWater(World world, double x, double ground, double z) {
        return ground != Double.NEGATIVE_INFINITY
                && GroundProbe.waterSurface(world, x, ground + 1.0, z) != Double.NEGATIVE_INFINITY;
    }
}
