package com.stonebreak.mobs.entities.ai.nav;

import com.openmason.engine.nav.NavPath;
import com.stonebreak.abi.MindsAbi.sbg_mind_state;
import com.stonebreak.mobs.entities.ai.Mind;
import org.joml.Vector3d;

import java.lang.foreign.MemorySegment;

/**
 * The route of a flyer, to be looked at: {@link AirSteering} plans and flies it. The airborne counterpart of {@link PathAgent}, for the debug overlay,
 * from any thread. It leads to a horizon along the bearing and not to the destination: a migration is hundreds of blocks long and the world is only
 * loaded near players.
 */
public final class AirPathAgent {

    private final Mind mind;

    AirPathAgent(Mind mind) {
        this.mind = mind;
    }

    /** Whether a planned route is being flown right now, as opposed to a bare bearing. */
    public boolean isFollowing() {
        return sbg_mind_state.get_air_follows(mind.state()) != 0;
    }

    public boolean hasGoal() {
        return sbg_mind_state.get_air_goal_set(mind.state()) != 0;
    }

    /** The route being flown, in the world; never null, possibly {@link NavPath#EMPTY}. */
    public NavPath path() {
        return PathAgent.path(mind, true);
    }

    /** Index of the waypoint currently being flown toward. */
    public int cursor() {
        return sbg_mind_state.get_air_point(mind.state());
    }

    /** Writes the destination into {@code out}; unchanged when there is none. */
    public Vector3d goal(Vector3d out) {
        MemorySegment s = mind.state();
        return hasGoal() ? out.set(sbg_mind_state.get_air_goal(s, 0), sbg_mind_state.get_air_goal(s, 1), sbg_mind_state.get_air_goal(s, 2)) : out;
    }
}
