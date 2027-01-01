package com.stonebreak.mobs.entities.ai.perception;

import com.stonebreak.abi.MindsAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.mobs.entities.EntityHost;
import com.stonebreak.mobs.entities.Place;
import com.stonebreak.world.World;
import org.joml.Vector3dc;

/**
 * Whether a straight line between two points is clear of solid blocks ({@code sbg_around_clear}) — a mob's line of sight to
 * whatever it is looking at, a player or its prey. Tall grass, flowers and saplings do not block it.
 */
public final class SightLine {

    /**
     * @param throughLeaves whether leaves let the view through
     * @return whether {@code eye} sees {@code point}; true without a world to block it
     */
    public boolean clear(World world, Vector3dc eye, Vector3dc point, boolean throughLeaves) {
        try (Scratch s = Scratch.open()) {
            return EntityHost.check(MindsAbi.sbg_around_clear(Place.of(world).handle(), s.point(eye), s.point(point), throughLeaves ? 1 : 0)) != 0;
        }
    }
}
