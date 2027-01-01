package com.stonebreak.frozen;

import com.stonebreak.mobs.entities.ai.nav.*;

/**
 * Says, from a mob's own routes, when the thing it is walking to is out of reach — at once, rather
 * than after standing there for a stall timer. A route search that found nothing ({@link
 * FrozenPathAgent.Status#NO_PATH}), or explored everything it could reach without finding the goal
 * ({@link FrozenPathAgent#routeSearchedOut}), is out of reach outright. A route cut short by the search
 * budget is walked to its end and searched again from there: if two ends in a row get no block
 * nearer the goal, it is out of reach. One per behaviour and target:
 * {@link #reset} when the target changes.
 */
public final class FrozenReachWatch {

    /** Partial-route ends in a row, none nearer than the one before, that make a goal unreachable. */
    static final int PARTIAL_ENDS = 2;

    private int ends;
    private float bestAtEnd = Float.MAX_VALUE;
    private boolean atEnd;

    public void reset() {
        ends = 0;
        bestAtEnd = Float.MAX_VALUE;
        atEnd = false;
    }

    /**
     * Call once per tick while walking to the goal.
     *
     * @param distanceToGoal the mob's distance to what it is after, now
     * @return whether the goal is out of reach
     */
    public boolean outOfReach(FrozenPathAgent nav, float distanceToGoal) {
        FrozenPathAgent.Status status = nav.status();
        if (status == FrozenPathAgent.Status.NO_PATH || nav.routeSearchedOut()) {
            return true; // no route, or a search that ran out of places to look: there is no way there
        }
        boolean endOfPartial = (status == FrozenPathAgent.Status.ARRIVED || status == FrozenPathAgent.Status.STUCK)
                && !nav.routeReachesGoal();
        if (!endOfPartial) {
            atEnd = false;
            return false;
        }
        if (atEnd) {
            return ends >= PARTIAL_ENDS; // still standing at the same end
        }
        atEnd = true;
        if (distanceToGoal < bestAtEnd - 1.0f) {
            bestAtEnd = distanceToGoal; // the leg got somewhere: the next search may finish it
            ends = 1;
        } else {
            ends++;
        }
        return ends >= PARTIAL_ENDS;
    }
}
