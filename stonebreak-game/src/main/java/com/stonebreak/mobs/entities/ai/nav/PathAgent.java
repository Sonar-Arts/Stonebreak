package com.stonebreak.mobs.entities.ai.nav;

import com.openmason.engine.nav.GroundProfile;
import com.openmason.engine.nav.NavPath;
import com.stonebreak.abi.MindsAbi;
import com.stonebreak.abi.MindsAbi.sbg_mind_state;
import com.stonebreak.abi.Scratch;
import com.stonebreak.mobs.entities.EntityHost;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.ai.Mind;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * One mob's navigation: ask it to go somewhere and it plans, re-plans, walks and gives up on its
 * own ({@code sbg_mind_walk}, {@code sbg_mind_go_to}).
 *
 * <p>This is the whole interface behaviours use. A behaviour calls {@link #moveTo} with wherever it
 * wants the mob — every tick if the target is moving — and {@link #tick} does the rest: throttling
 * searches, adopting results when they arrive, advancing along waypoints, jumping ledges the route
 * planned for, noticing when the mob is wedged, and stopping when it arrives. Behaviours never see
 * a search or a thread.
 *
 * <p>Searches run at the end of the world tick, so there is always a tick
 * between asking and having a route. The mob holds position through it rather than blundering off in
 * the goal's rough direction — a wrong first step is worse than a late one.
 */
public final class PathAgent {

    public enum Status {
        /** No destination asked for. */
        IDLE,
        /** A destination is set and a search is in flight. */
        SEARCHING,
        /** Walking a route. */
        FOLLOWING,
        /** Reached the end of the route. */
        ARRIVED,
        /** The search could not find a way there; the destination is unreachable for now. */
        NO_PATH,
        /** Wedged: the mob is trying to move and is not moving. */
        STUCK
    }

    private static final Status[] STATUSES = Status.values();

    private final Steering steering;
    private final Mind mind;

    public PathAgent(LivingEntity entity, Steering steering) {
        this(entity, steering, NavProfiles.forEntity(entity));
    }

    public PathAgent(LivingEntity entity, Steering steering, GroundProfile profile) {
        this.steering = steering;
        mind = steering.mind();
        try (Scratch s = Scratch.open()) {
            EntityHost.check(MindsAbi.sbg_mind_walk(mind.handle(), NavProfiles.write(s, profile)));
        }
    }

    public Steering steering() {
        return steering;
    }

    /** The mind this is a part of. */
    public Mind mind() {
        return mind;
    }

    // ── Commands ─────────────────────────────────────────────────────────────

    /**
     * Sets where the mob should go. Safe and cheap to call every tick with a moving target — the
     * agent replans only when the goal has actually drifted, or when it has no route to follow.
     *
     * @param goalRadius      how close counts as arrival; at least 1 for a moving target
     * @param speedMultiplier scales the mob's base move speed while walking this route
     */
    public void moveTo(Vector3dc goal, float goalRadius, float speedMultiplier) {
        try (Scratch s = Scratch.open()) {
            EntityHost.check(MindsAbi.sbg_mind_go_to(mind.handle(), s.point(goal), goalRadius, speedMultiplier));
        }
    }

    /** Abandons the destination and the route, and stops the mob where it stands. */
    public void stop() {
        EntityHost.check(MindsAbi.sbg_mind_stay(mind.handle()));
    }

    public void tick(float deltaTime) {
        EntityHost.check(MindsAbi.sbg_mind_walk_on(mind.handle(), deltaTime));
    }

    /**
     * Whether the last route this agent was given reaches its destination — false for a partial
     * route, which ends as close as the search could get (the search ran out of budget, or the
     * goal cannot be reached at all). Still answers after the route is walked and cleared, so a
     * behaviour seeing {@link Status#ARRIVED} can tell "there" from "as far as the route went".
     */
    public boolean routeReachesGoal() {
        int way = sbg_mind_state.get_way(mind.state());
        return way == MindsAbi.SBG_WAY_NONE || way == MindsAbi.SBG_WAY_FOUND;
    }

    /**
     * Whether the search behind the last route explored everything it could reach and the goal was
     * not among it — the goal cannot be walked to from here (not merely too far for one search).
     */
    public boolean routeSearchedOut() {
        return sbg_mind_state.get_way(mind.state()) == MindsAbi.SBG_WAY_NO_FURTHER;
    }

    // ── State ────────────────────────────────────────────────────────────────

    public Status status() {
        return STATUSES[sbg_mind_state.get_walk(mind.state())];
    }

    /** Whether the agent is walking a route right now. */
    public boolean isFollowing() {
        return status() == Status.FOLLOWING;
    }

    /**
     * Whether the agent has finished with its destination one way or another — arrived, gave up, or
     * got wedged. Behaviours use this to know when to pick a new goal.
     */
    public boolean isSettled() {
        Status status = status();
        return status == Status.ARRIVED || status == Status.NO_PATH || status == Status.STUCK;
    }

    public boolean hasGoal() {
        return sbg_mind_state.get_walk_goal_set(mind.state()) != 0;
    }

    // ── Debug ────────────────────────────────────────────────────────────────

    /** The route being followed, in the world; never null, possibly {@link NavPath#EMPTY}. For the debug overlay, from any thread. */
    public NavPath path() {
        return path(mind, false);
    }

    static NavPath path(Mind mind, boolean air) {
        try (Scratch s = Scratch.open()) {
            MemorySegment complete = s.bytes(4);
            int room = 64;
            MemorySegment points = s.bytes(24L * room);
            int n = MindsAbi.sbg_mind_route(mind.handle(), air ? 1 : 0, points, room, complete);
            if (n > room) {
                room = n;
                points = s.bytes(24L * room);
                n = Math.min(room, MindsAbi.sbg_mind_route(mind.handle(), air ? 1 : 0, points, room, complete));
            }
            double[] xyz = new double[n * 3];
            MemorySegment.copy(points, ValueLayout.JAVA_DOUBLE, 0, xyz, 0, xyz.length);
            return NavPath.of(xyz, n > 0 && complete.get(ValueLayout.JAVA_INT, 0) != 0);
        }
    }

    /** Index of the waypoint currently being walked toward. */
    public int cursor() {
        return sbg_mind_state.get_walk_point(mind.state());
    }

    /** Writes the destination into {@code out}; unchanged when there is none. */
    public Vector3d goal(Vector3d out) {
        MemorySegment s = mind.state();
        return hasGoal() ? out.set(sbg_mind_state.get_walk_goal(s, 0), sbg_mind_state.get_walk_goal(s, 1), sbg_mind_state.get_walk_goal(s, 2)) : out;
    }

    /** Releases navigation state when the entity is removed. */
    public void cleanup() {
        stop();
    }
}
