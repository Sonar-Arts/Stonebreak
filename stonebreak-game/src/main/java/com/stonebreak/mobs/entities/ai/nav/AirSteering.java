package com.stonebreak.mobs.entities.ai.nav;

import com.stonebreak.abi.MindsAbi;
import com.stonebreak.abi.MindsAbi.sbg_mind_state;
import com.stonebreak.abi.MindsAbi.sbg_wings;
import com.stonebreak.abi.Scratch;
import com.stonebreak.mobs.entities.EntityHost;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.ai.Mind;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Flying ({@code sbg_mind_wings}, {@code sbg_fly_*}): how an airborne mob turns a route into motion, clears the terrain the route was too
 * coarse to see, and gets itself unstuck.
 *
 * <p>Two layers, and the split between them is the whole design:
 *
 * <ul>
 *   <li><b>The route</b> decides <em>which way round the mountain</em>. It
 *       is a real A* search over coarse air cells, re-planned to a moving horizon, and it is the
 *       only thing here that can see an obstacle it would take ten seconds to fly past.</li>
 *   <li><b>The look-ahead</b> decides <em>what to do about the tree</em>. It probes a few
 *       columns along the direction actually being flown and lifts the flyer over anything the
 *       route's four-block cells rounded away, without ever pulling it below the route.</li>
 * </ul>
 *
 * <p>When there is no route — the first second of a flight, a saturated pathfinder, a search that
 * came back empty — the look-ahead is also the whole avoidance. That fallback is why a flyer never freezes
 * waiting for a search.
 */
public class AirSteering {

    /** Below this squared horizontal offset a target gives no usable heading. */
    protected static final float MIN_HEADING_SQUARED = 0.01f;

    /**
     * How one kind of flyer handles.
     *
     * @param climbSpeed    blocks per second up, at most
     * @param descendSpeed  blocks per second down, at most
     * @param turnSpeed     degrees per second its body turns in flight
     * @param lookahead     how far ahead terrain is probed, in blocks
     * @param clearance     how far above terrain ahead it flies, in blocks
     * @param halfSpan      how far to each side the look-ahead probes too; 0 for a body one column wide
     * @param banks         whether it only ever flies the way it faces, and so comes round in an arc;
     *                      otherwise it changes direction at once and its body turns after
     */
    public record Tuning(float climbSpeed, float descendSpeed, float turnSpeed, float lookahead,
                         float clearance, float halfSpan, boolean banks) {
    }

    private final Mind mind;
    private final AirPathAgent route;

    /** {@code motion} is the one that moves the same {@code flyer}: what that runs into is what {@link #applyStuckRecovery} goes by. */
    public AirSteering(LivingEntity flyer, AirborneMotion motion, Steering steering, Tuning tuning) {
        mind = steering.mind();
        route = new AirPathAgent(mind);
        try (Scratch s = Scratch.open()) {
            MemorySegment w = s.bytes(sbg_wings.BYTES);
            sbg_wings.set_climb(w, tuning.climbSpeed());
            sbg_wings.set_sink(w, tuning.descendSpeed());
            sbg_wings.set_turn(w, tuning.turnSpeed());
            sbg_wings.set_ahead(w, tuning.lookahead());
            sbg_wings.set_clearance(w, tuning.clearance());
            sbg_wings.set_half_span(w, tuning.halfSpan());
            sbg_wings.set_banks(w, tuning.banks() ? 1 : 0);
            EntityHost.check(MindsAbi.sbg_mind_wings(mind.handle(), w));
        }
    }

    public final void setCruiseAltitude(double altitude) {
        EntityHost.check(MindsAbi.sbg_fly_cruise(mind.handle(), altitude));
    }

    public final double cruiseAltitude() {
        return sbg_mind_state.get_cruise(mind.state());
    }

    /** Flies this much higher over everything, for a load hanging that far below the flyer's feet; 0 for none. */
    public final void setLoad(float hangingBlocks) {
        EntityHost.check(MindsAbi.sbg_fly_load(mind.handle(), hangingBlocks));
    }

    /** The planned route, for the debug overlay. */
    public final AirPathAgent route() {
        return route;
    }

    /** Clears the per-flight state so a new flight does not inherit the last one's detours. */
    public final void reset() {
        EntityHost.check(MindsAbi.sbg_fly_begin(mind.handle()));
    }

    /** Releases the route when the flyer lands. */
    public final void releaseRoute() {
        EntityHost.check(MindsAbi.sbg_fly_end(mind.handle()));
    }

    /**
     * Turns the flyer to face the way it is travelling, at flight turn rate.
     *
     * <p>For the phases that drive velocity themselves instead of going through {@link #steerTo} —
     * the takeoff climb-out — which would otherwise hold the heading they launched with all the way
     * up, and fly visibly sideways whenever the route curved during the climb.
     *
     * @param direction normalized horizontal travel direction
     */
    public final void faceTravel(Vector3f direction, float deltaTime) {
        EntityHost.check(MindsAbi.sbg_fly_face(mind.handle(), direction.x, direction.z, deltaTime));
    }

    /**
     * Turns the flyer toward {@code direction} (normalized, horizontal) and makes that the way it can fly
     * this tick: where it faces, slower the farther it still has to come round.
     */
    public final void bank(Vector3f direction, float turnSpeedDegPerSec, float deltaTime) {
        try (Scratch s = Scratch.open()) {
            MemorySegment way = s.floats(direction.x, direction.z);
            EntityHost.check(MindsAbi.sbg_fly_bank(mind.handle(), way, turnSpeedDegPerSec, deltaTime));
            direction.set(way.getAtIndex(ValueLayout.JAVA_FLOAT, 0), 0f, way.getAtIndex(ValueLayout.JAVA_FLOAT, 1));
        }
    }

    /**
     * Steers toward a 3D point at the given horizontal speed, matching its altitude with a clamped
     * vertical rate.
     */
    public final void steerTo(Vector3dc target, float speed, float deltaTime) {
        try (Scratch s = Scratch.open()) {
            EntityHost.check(MindsAbi.sbg_fly_to(mind.handle(), s.point(target), speed, deltaTime));
        }
    }

    /**
     * Advances the route plan toward {@code destination} and writes the point to fly at into
     * {@code out} — the next waypoint of a planned route, or the bearing to the destination while
     * one is being searched for.
     *
     * <p>Called once per tick by whichever phase owns the flyer, so takeoff climbs along the route
     * rather than straight at a ridge it is about to have to go round.
     */
    public final Vector3d routeTarget(Vector3dc destination, float deltaTime, Vector3d out) {
        try (Scratch s = Scratch.open()) {
            MemorySegment next = s.bytes(24);
            EntityHost.check(MindsAbi.sbg_fly_way(mind.handle(), s.point(destination), deltaTime, next));
            return out.set(next.getAtIndex(ValueLayout.JAVA_DOUBLE, 0), next.getAtIndex(ValueLayout.JAVA_DOUBLE, 1), next.getAtIndex(ValueLayout.JAVA_DOUBLE, 2));
        }
    }

    /**
     * Cruises toward a destination along the planned route, with the terrain look-ahead layered
     * underneath it.
     */
    public final void steerAlongRoute(Vector3dc destination, float speed, float deltaTime) {
        try (Scratch s = Scratch.open()) {
            EntityHost.check(MindsAbi.sbg_fly_along(mind.handle(), s.point(destination), speed, deltaTime));
        }
    }

    /**
     * Flies at a nearby point at cruise altitude without planning a route: the look-ahead alone lifts
     * the flyer over terrain and arcs it round walls.
     */
    public final void steerDirect(Vector3dc target, float speed, float deltaTime) {
        try (Scratch s = Scratch.open()) {
            EntityHost.check(MindsAbi.sbg_fly_straight(mind.handle(), s.point(target), speed, deltaTime));
        }
    }

    /**
     * Cheap, scan-free recovery for an airborne flyer that flew into a solid block: it climbs the face, arcs toward the clearer side, and if
     * still pinned pops straight over — or backs out when a ceiling blocks the climb. Hitting something is also proof the route was wrong about
     * this bit of sky, so the first frame of contact asks for a new one.
     */
    public final void applyStuckRecovery(float deltaTime) {
        EntityHost.check(MindsAbi.sbg_fly_free(mind.handle(), deltaTime));
    }
}
