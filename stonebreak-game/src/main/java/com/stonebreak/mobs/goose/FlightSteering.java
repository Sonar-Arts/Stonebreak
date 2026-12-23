package com.stonebreak.mobs.goose;

import com.stonebreak.mobs.entities.ai.nav.AirProbe;
import com.stonebreak.mobs.entities.ai.nav.AirSteering;
import com.stonebreak.mobs.entities.ai.nav.AirborneMotion;
import com.stonebreak.mobs.entities.ai.nav.Steering;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

/**
 * A goose's flying: the shared {@link AirSteering} with a goose's numbers, plus what only a flock
 * needs — the pivot before takeoff, and formation slots that give way to terrain.
 *
 * <p>Only a flock leader or a lone flyer steers along a route; followers hold slots on the leader's
 * trail, so the whole formation inherits the route without every goose paying for a search.
 */
final class FlightSteering extends AirSteering {

    // ─── Speeds ──────────────────────────────────────────────────────────────
    static final float MAX_FLY_SPEED = 9.0f;
    static final float CRUISE_FLY_SPEED = 6.0f;
    static final float CLIMB_SPEED = 4.5f;
    static final float DESCEND_SPEED = 3.5f;
    static final float FLIGHT_TURN_SPEED = 160.0f; // degrees/sec
    /** Turn rate for the pre-takeoff pivot. Brisk enough to be a beat, slow enough to read as one. */
    static final float GROUND_TURN_SPEED = 200.0f; // degrees/sec

    // ─── Terrain look-ahead ──────────────────────────────────────────────────
    private static final float LOOKAHEAD_DISTANCE = 28.0f;
    private static final float PATH_CLEARANCE = 6.0f;

    private static final Tuning TUNING = new Tuning(CLIMB_SPEED, DESCEND_SPEED, FLIGHT_TURN_SPEED,
            LOOKAHEAD_DISTANCE, PATH_CLEARANCE, 0.0f, false);

    // ─── Formation slots ─────────────────────────────────────────────────────
    /** Airspace a wingman needs to hold its slot without clipping anything. */
    private static final float SLOT_CLEARANCE = 1.5f;

    /**
     * How far a blocked slot is pulled in toward the leader's own line, in order. The V narrows
     * into an echelon and then into a column as the corridor tightens, which is the shape a
     * formation has to take to get through a pass at all.
     */
    private static final float[] SLOT_COMPRESSION = {0.6f, 0.3f, 0.0f};

    /** Lifts tried after compression fails — over a ridge the wing rides above the spine. */
    private static final float[] SLOT_LIFTS = {2.0f, 4.0f, 7.0f};

    private final Goose goose;
    private final Steering steering;

    private final Vector3f heading = new Vector3f();
    private final Vector3d waypoint = new Vector3d();
    private final Vector3d slotScratch = new Vector3d();

    FlightSteering(Goose goose, AirborneMotion motion, Steering steering) {
        super(goose, motion, steering, TUNING);
        this.goose = goose;
        this.steering = steering;
    }

    /** Kills horizontal drift, leaving gravity and rotation alone — the pre-takeoff pivot. */
    void stopHorizontal() {
        steering.stopMoving();
    }

    /**
     * Turns the goose on the spot toward the way it is about to fly, and reports how far round it
     * still has to go in degrees.
     *
     * <p>Called while it is still on the ground. A goose leaves the ground at nine blocks a second,
     * and turning only once airborne means the first second of every flight is spent travelling
     * sideways or backwards relative to its model — the turn belongs before the launch, not after.
     *
     * <p>It aims at the <em>route's</em> first leg rather than at the destination, which is the
     * whole point of doing it here: a goose that has to go round a ridge should already be pointing
     * at the way round it, not at the ridge.
     */
    float faceFlightDirection(Vector3dc destination, float deltaTime) {
        routeTarget(destination, deltaTime, waypoint);

        Vector3d position = goose.getPosition();
        heading.set((float) (waypoint.x - position.x), 0.0f, (float) (waypoint.z - position.z));
        if (heading.lengthSquared() < MIN_HEADING_SQUARED) {
            // The first waypoint is straight overhead — normal, since the route starts by climbing
            // out of the ground the goose is standing on. Fall back to the far destination, which
            // is the direction the flight is ultimately going.
            heading.set((float) (destination.x() - position.x), 0.0f, (float) (destination.z() - position.z));
        }
        if (heading.lengthSquared() < MIN_HEADING_SQUARED) {
            return 0.0f; // nowhere to point; nothing to wait for
        }

        heading.normalize();
        steering.faceDirection(heading, GROUND_TURN_SPEED, deltaTime);
        return steering.yawErrorTo(heading);
    }

    /**
     * Resolves a wingman's formation slot against the terrain: the slot itself when the air there
     * is clear, otherwise the formation compressed toward the leader's own line, otherwise the same
     * line flown higher.
     *
     * <p>This is what lets a V get through a mountain pass. The leader's line is known-good — it is
     * being flown — so collapsing toward it is always an improvement, and a formation that arrives
     * at a gap as a V and leaves it as a column has done exactly the right thing.
     *
     * @param slot  the wingman's ideal position in the formation
     * @param spine the point on the leader's trail the slot is offset from
     * @return a point to fly at; never the inside of a hillside if any of the candidates is clear
     */
    Vector3dc resolveFormationSlot(Vector3dc slot, Vector3dc spine) {
        if (isSlotClear(slot)) {
            return slot;
        }

        for (float keep : SLOT_COMPRESSION) {
            slotScratch.set(spine).lerp(slot, keep);
            if (isSlotClear(slotScratch)) {
                return slotScratch;
            }
        }
        for (float lift : SLOT_LIFTS) {
            slotScratch.set(spine.x(), spine.y() + lift, spine.z());
            if (isSlotClear(slotScratch)) {
                return slotScratch;
            }
        }
        // Nothing clear anywhere near: fly the spine regardless. It is where the leader is, and the
        // leader is not inside a mountain.
        return slotScratch.set(spine);
    }

    private boolean isSlotClear(Vector3dc slot) {
        return AirProbe.isClear(goose.getWorld(), slot.x(), slot.y(), slot.z(), SLOT_CLEARANCE);
    }
}
