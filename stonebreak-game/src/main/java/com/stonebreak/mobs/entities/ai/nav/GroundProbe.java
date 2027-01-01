package com.stonebreak.mobs.entities.ai.nav;

import com.stonebreak.abi.MindsAbi;
import com.stonebreak.mobs.entities.EntityHost;
import com.stonebreak.mobs.entities.Place;
import com.stonebreak.world.World;

/**
 * Small local column queries for behaviours that need to know about the ground or the water right
 * here — not where to walk, which is {@link PathAgent}'s job. They read the cells that bodies collide with: a cell counts as
 * ground when it collides with mobs and fills its cell (a snow layer or a stair tread is not).
 */
public final class GroundProbe {

    private GroundProbe() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * The Y of the first standable surface in the column at (x, z) — a solid block with space
     * above it — scanning down from a little above {@code startY}.
     *
     * @return the surface height, or {@link Double#NEGATIVE_INFINITY} if the column has none
     */
    public static double groundLevel(World world, double x, double z, double startY) {
        return EntityHost.check(MindsAbi.sbg_around_ground(Place.of(world).handle(), x, z, startY));
    }

    /**
     * The top face of the highest water block near (x, y, z), or
     * {@link Double#NEGATIVE_INFINITY} when there is no water within reach.
     */
    public static double waterSurface(World world, double x, double y, double z) {
        return EntityHost.check(MindsAbi.sbg_around_water(Place.of(world).handle(), x, y, z));
    }
}
