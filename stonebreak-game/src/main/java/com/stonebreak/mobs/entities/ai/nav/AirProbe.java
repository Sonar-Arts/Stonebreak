package com.stonebreak.mobs.entities.ai.nav;

import com.stonebreak.abi.MindsAbi;
import com.stonebreak.mobs.entities.EntityHost;
import com.stonebreak.mobs.entities.Place;
import com.stonebreak.world.World;
import org.joml.Vector3dc;

/**
 * Small local airspace queries for flying behaviours — is this bit of sky clear, and how high is
 * the ground under that column. The airborne counterpart of {@link GroundProbe}; routing is {@link AirPathAgent}'s job.
 *
 * <p><b>Unloaded chunks read as clear here</b>, which is the opposite of what a search does and is
 * deliberate: a local probe is deciding whether to swerve <em>right now</em>, and treating every unloaded column as
 * a wall would have birds jinking around nothing at the edge of the loaded world.
 */
public final class AirProbe {

    private AirProbe() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * Whether the axis-aligned box of half-extent {@code radius} around a point contains no solid
     * block — the question "could a bird sit here".
     */
    public static boolean isClear(World world, double x, double y, double z, float radius) {
        return EntityHost.check(MindsAbi.sbg_around_free(Place.of(world).handle(), x, y, z, radius)) != 0;
    }

    /**
     * Top face of the highest solid block within scan range of {@code fromY} in one column, or
     * {@link Double#NEGATIVE_INFINITY} when the corridor there is clear.
     */
    public static double columnPeak(World world, double x, double z, double fromY) {
        return EntityHost.check(MindsAbi.sbg_around_peak(Place.of(world).handle(), x, z, fromY));
    }

    /**
     * Whether there is something solid above a body standing at {@code feet} — a canopy, a roof, an
     * overhang. Open sky is nothing solid within the scan range above the top of the body.
     */
    public static boolean isCovered(World world, Vector3dc feet, float bodyHeight) {
        return columnPeak(world, feet.x(), feet.z(), feet.y()) > feet.y() + bodyHeight;
    }

    /**
     * The highest solid top within {@code radius} blocks of a point, or the point's own height when
     * the air around it is clear — how high a bird launching here must lift before it can safely
     * start moving sideways.
     */
    public static double localCoverTop(World world, Vector3dc feet, int radius) {
        return EntityHost.check(MindsAbi.sbg_around_cover(Place.of(world).handle(), feet.x(), feet.y(), feet.z(), radius));
    }
}
