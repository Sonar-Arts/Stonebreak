package com.stonebreak.frozen;

import com.stonebreak.mobs.entities.ai.nav.*;

import com.openmason.engine.nav.NavProbes;
import com.openmason.engine.physics.PhysicsWorld;
import com.stonebreak.mobs.entities.PhysicsFrame;
import com.stonebreak.world.World;
import com.stonebreak.world.physics.WorldPhysics;
import org.joml.Vector3dc;

/**
 * Small local airspace queries for flying behaviours — is this bit of sky clear, and how high is
 * the ground under that column. The airborne counterpart of {@link FrozenGroundProbe}, and here for the
 * same reason: a flyer holding formation or checking the corridor a second ahead of itself needs an
 * answer about one small volume this instant.
 *
 * <p>Routing is {@link FrozenAirPathAgent}'s job, not this class's.
 *
 * <p><b>Unloaded chunks read as clear here</b>, which is the opposite of what a search does and is
 * deliberate. A search is choosing between routes and can afford to prefer the ones it can see; a
 * local probe is deciding whether to swerve <em>right now</em>, and treating every unloaded column as
 * a wall would have birds jinking around nothing at the edge of the loaded world.
 *
 * <p>Answered from the world's physics cache by the engine ({@link NavProbes}): a cell is solid when
 * it collides with mobs and fills its cell.
 */
public final class FrozenAirProbe {

    /** How far above and below a column the peak scan looks. */
    private static final int PEAK_SCAN_RANGE = 32;

    private FrozenAirProbe() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * Whether the axis-aligned box of half-extent {@code radius} around a point contains no solid
     * block — the question "could a bird sit here".
     */
    public static boolean isClear(World world, double x, double y, double z, float radius) {
        if (world == null) {
            return true;
        }
        PhysicsWorld p = WorldPhysics.of(world).engine();
        return NavProbes.isClear(p, x - PhysicsFrame.originX(p), y - PhysicsFrame.originY(p),
                z - PhysicsFrame.originZ(p), radius, WorldPhysics.MOB_MASK);
    }

    /**
     * Top face of the highest solid block within scan range of {@code fromY} in one column, or
     * {@link Float#NEGATIVE_INFINITY} when the corridor there is clear.
     */
    public static double columnPeak(World world, double x, double z, double fromY) {
        if (world == null) {
            return Double.NEGATIVE_INFINITY;
        }
        PhysicsWorld p = WorldPhysics.of(world).engine();
        long ox = PhysicsFrame.originX(p), oy = PhysicsFrame.originY(p), oz = PhysicsFrame.originZ(p);
        return NavProbes.columnPeak(p, x - ox, z - oz, fromY - oy, PEAK_SCAN_RANGE,
                WorldPhysics.MOB_MASK) + oy;
    }

    /**
     * Whether there is something solid above a body standing at {@code feet} — a canopy, a roof, an
     * overhang. Open sky is nothing solid within the scan range above the top of the body.
     */
    public static boolean isCovered(World world, Vector3dc feet, float bodyHeight) {
        double peak = columnPeak(world, feet.x(), feet.z(), feet.y());
        return peak != Double.NEGATIVE_INFINITY && peak > feet.y() + bodyHeight;
    }

    /**
     * The highest solid top within {@code radius} blocks of a point, or the point's own height when
     * the air around it is clear — how high a bird launching here must lift before it can safely
     * start moving sideways.
     */
    public static double localCoverTop(World world, Vector3dc feet, int radius) {
        double top = feet.y();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                double peak = columnPeak(world, feet.x() + dx, feet.z() + dz, feet.y());
                if (peak != Double.NEGATIVE_INFINITY) {
                    top = Math.max(top, peak);
                }
            }
        }
        return top;
    }
}
