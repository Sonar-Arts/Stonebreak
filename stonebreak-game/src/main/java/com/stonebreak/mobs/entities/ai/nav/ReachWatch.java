package com.stonebreak.mobs.entities.ai.nav;

import com.stonebreak.abi.MindsAbi;
import com.stonebreak.abi.MindsAbi.sbg_reach;
import com.stonebreak.mobs.entities.EntityHost;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * Says, from a mob's own routes, when the thing it is walking to is out of reach — at once, rather
 * than after standing there for a stall timer ({@code sbg_reach_lost}). One per behaviour and target:
 * {@link #reset} when the target changes.
 */
public final class ReachWatch {

    private final MemorySegment reach = Arena.ofAuto().allocate(sbg_reach.BYTES, sbg_reach.ALIGN);

    public void reset() {
        reach.fill((byte) 0);
    }

    /**
     * Call once per tick while walking to the goal.
     *
     * @param distanceToGoal the mob's distance to what it is after, now
     * @return whether the goal is out of reach
     */
    public boolean outOfReach(PathAgent nav, float distanceToGoal) {
        return EntityHost.check(MindsAbi.sbg_reach_lost(reach, nav.mind().handle(), distanceToGoal)) != 0;
    }
}
