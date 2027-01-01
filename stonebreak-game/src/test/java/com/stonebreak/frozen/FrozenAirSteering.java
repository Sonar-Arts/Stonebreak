package com.stonebreak.frozen;

import com.stonebreak.mobs.entities.ai.nav.*;

import com.stonebreak.mobs.entities.LivingEntity;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

/**
 * Flying: how an airborne mob turns a route into motion, clears the terrain the route was too
 * coarse to see, and gets itself unstuck.
 *
 * <p>Two layers, and the split between them is the whole design:
 *
 * <ul>
 *   <li><b>The route</b> ({@link FrozenAirPathAgent}) decides <em>which way round the mountain</em>. It
 *       is a real A* search over coarse air cells, re-planned to a moving horizon, and it is the
 *       only thing here that can see an obstacle it would take ten seconds to fly past.</li>
 *   <li><b>The look-ahead</b> below decides <em>what to do about the tree</em>. It probes a few
 *       columns along the direction actually being flown and lifts the flyer over anything the
 *       route's four-block cells rounded away, without ever pulling it below the route.</li>
 * </ul>
 *
 * <p>When there is no route — the first second of a flight, a saturated pathfinder, a search that
 * came back empty — the look-ahead is also the whole avoidance, arcing around walls it cannot
 * out-climb exactly as it did before routing existed. That fallback is why a flyer never freezes
 * waiting for a search.
 *
 * <p>Ground movement routes too, through a different domain — see {@code FrozenPathAgent}. The split
 * between them is a graph of surfaces versus a graph of free space.
 */
public class FrozenAirSteering {

    /** Below this squared horizontal offset a target gives no usable heading. */
    protected static final float MIN_HEADING_SQUARED = 0.01f;

    private static final float TERRAIN_SCAN_INTERVAL = 0.5f;
    private static final int LOOKAHEAD_SAMPLES = 3;
    private static final float GO_AROUND_DEG = 25.0f;
    private static final float GO_AROUND_DURATION = 1.5f;

    /** What a banking flyer keeps of its speed at least, however far it still has to come round. */
    private static final float MIN_BANK_PACE = 0.35f;

    private static final float STUCK_POP_THRESHOLD = 0.8f;
    /** How much faster than its usual climb a pinned flyer pops over what holds it. */
    private static final float STUCK_POP_FACTOR = 1.6f;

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

    private final LivingEntity flyer;
    private final FrozenAirborneMotion motion;
    private final FrozenSteering steering;
    private final Tuning tuning;
    private final FrozenAirPathAgent route;

    private double cruiseAltitude;
    /**
     * Altitude the scanned terrain demands regardless of cruise, or {@link Double#NEGATIVE_INFINITY}
     * when the corridor ahead is clear. Kept separate from the cruise altitude so that a route
     * deliberately dipping through a pass is never yanked back up to cruise, while still being
     * floored by the ridge the route's coarse cells could not see.
     */
    private double terrainFloor = Double.NEGATIVE_INFINITY;
    /** How far what the flyer carries hangs below its feet. */
    private float load;
    private float terrainScanTimer;
    private float lateralBiasTimer;
    private int lateralBiasSign;
    private float stuckTimer;

    private final Vector3f heading = new Vector3f();
    private final Vector3d waypoint = new Vector3d();

    public FrozenAirSteering(LivingEntity flyer, FrozenAirborneMotion motion, FrozenSteering steering, Tuning tuning) {
        this.flyer = flyer;
        this.motion = motion;
        this.steering = steering;
        this.tuning = tuning;
        this.route = new FrozenAirPathAgent(flyer);
    }

    public final void setCruiseAltitude(double altitude) {
        this.cruiseAltitude = altitude;
        route.setCruiseAltitude(altitude);
    }

    public final double cruiseAltitude() {
        return cruiseAltitude;
    }

    /** Flies this much higher over everything, for a load hanging that far below the flyer's feet; 0 for none. */
    public final void setLoad(float hangingBlocks) {
        this.load = hangingBlocks;
    }

    /** The planned route, for the debug overlay. */
    public final FrozenAirPathAgent route() {
        return route;
    }

    /** Clears the per-flight state so a new flight does not inherit the last one's detours. */
    public final void reset() {
        terrainScanTimer = 0.0f;
        lateralBiasTimer = 0.0f;
        lateralBiasSign = 0;
        stuckTimer = 0.0f;
        terrainFloor = Double.NEGATIVE_INFINITY;
        route.stop();
    }

    /** Releases the route when the flyer lands. */
    public final void releaseRoute() {
        route.stop();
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
        steering.faceDirection(direction, tuning.turnSpeed(), deltaTime);
    }

    /**
     * Turns the flyer toward {@code direction} (normalized, horizontal) and makes that the way it can fly
     * this tick: where it faces, slower the farther it still has to come round.
     */
    public final void bank(Vector3f direction, float turnSpeedDegPerSec, float deltaTime) {
        steering.faceDirection(direction, turnSpeedDegPerSec, deltaTime);
        float pace = (float) Math.cos(Math.toRadians(steering.yawErrorTo(direction)));
        Vector3f forward = flyer.getForwardDirection();
        direction.set(forward.x, 0.0f, forward.z).mul(Math.max(MIN_BANK_PACE, pace));
    }

    /**
     * Steers toward a 3D point at the given horizontal speed, matching its altitude with a clamped
     * vertical rate.
     */
    public final void steerTo(Vector3dc target, float speed, float deltaTime) {
        Vector3d position = flyer.getPosition();
        Vector3f velocity = flyer.getVelocity();

        heading.set((float) (target.x() - position.x), 0.0f, (float) (target.z() - position.z));
        if (heading.lengthSquared() > MIN_HEADING_SQUARED) {
            heading.normalize();
            if (tuning.banks()) {
                bank(heading, tuning.turnSpeed(), deltaTime);
            } else {
                faceTravel(heading, deltaTime);
            }
            velocity.x = heading.x * speed;
            velocity.z = heading.z * speed;
        } else {
            velocity.x = 0.0f;
            velocity.z = 0.0f;
        }

        float dy = (float) (target.y() - position.y);
        velocity.y = Math.max(-tuning.descendSpeed(), Math.min(tuning.climbSpeed(), dy * 2.0f));
        flyer.setVelocity(velocity);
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
        // Plan at the altitude the flyer actually needs, not the one it set out at. Cruise is fixed
        // at takeoff and stays an absolute Y for the whole flight, so over rising ground it can sit
        // below the terrain — and a route planned at a buried altitude spends its search snapping
        // the goal out of a hillside instead of finding the way past it.
        route.setCruiseAltitude(clearAltitude());
        route.moveTo(destination);
        route.tick(deltaTime);
        return route.steerTarget(out);
    }

    /**
     * Cruises toward a destination along the planned route, with the terrain look-ahead layered
     * underneath it.
     */
    public final void steerAlongRoute(Vector3dc destination, float speed, float deltaTime) {
        routeTarget(destination, deltaTime, waypoint);
        steerClear(route.isFollowing(), speed, deltaTime);
    }

    /**
     * Flies at a nearby point at cruise altitude without planning a route: the look-ahead alone lifts
     * the flyer over terrain and arcs it round walls.
     */
    public final void steerDirect(Vector3dc target, float speed, float deltaTime) {
        waypoint.set(target);
        steerClear(false, speed, deltaTime);
    }

    /** Flies at {@link #waypoint}, over the terrain ahead. */
    private void steerClear(boolean routing, float speed, float deltaTime) {
        terrainScanTimer -= deltaTime;
        lateralBiasTimer -= deltaTime;
        if (terrainScanTimer <= 0.0f) {
            terrainScanTimer = TERRAIN_SCAN_INTERVAL;
            // Scan toward where the flyer is actually going, not toward the far destination — during
            // a detour those are different directions, and scanning the wrong one is scanning
            // nothing.
            scanAhead(waypoint, speed, routing);
        }

        Vector3d position = flyer.getPosition();
        if (routing) {
            // The route owns the line; the scan only ever raises the floor under it.
            waypoint.y = Math.max(waypoint.y + load, terrainFloor);
        } else {
            waypoint.y = clearAltitude();
            if (lateralBiasTimer > 0.0f) {
                heading.set((float) (waypoint.x - position.x), 0.0f, (float) (waypoint.z - position.z));
                if (heading.lengthSquared() > MIN_HEADING_SQUARED) {
                    heading.normalize();
                    rotateY(heading, GO_AROUND_DEG * lateralBiasSign);
                    waypoint.set(position.x + heading.x * tuning.lookahead(),
                            waypoint.y,
                            position.z + heading.z * tuning.lookahead());
                }
            }
        }
        steerTo(waypoint, speed, deltaTime);
    }

    /** Cruise altitude, or what the terrain ahead demands when that is higher. */
    private double clearAltitude() {
        return Math.max(cruiseAltitude, terrainFloor);
    }

    /**
     * Cheap, scan-free recovery for an airborne flyer that flew into a solid block. Flight collision
     * slides along walls rather than stopping, so a flyer can end up pinned: it climbs the face
     * (walls are finite and cruise leaves plenty of headroom), arcs toward the clearer side, and if
     * still pinned pops straight over — or backs out when a ceiling blocks the climb.
     *
     * <p>Hitting something is also proof the route was wrong about this bit of sky, so the first
     * frame of contact throws the route away and asks for a new one.
     */
    public final void applyStuckRecovery(float deltaTime) {
        if (!motion.blockedHorizontally()) {
            stuckTimer = Math.max(0.0f, stuckTimer - deltaTime * 2.0f);
            return;
        }

        if (stuckTimer == 0.0f) {
            route.replan();
        }
        stuckTimer += deltaTime;
        Vector3d position = flyer.getPosition();
        Vector3f velocity = flyer.getVelocity();

        velocity.y = Math.max(velocity.y, tuning.climbSpeed());
        // Raise the floor too, or the climb relaxes away before the next periodic scan.
        terrainFloor = Math.max(terrainFloor, position.y + tuning.clearance());

        if (lateralBiasTimer <= 0.0f) {
            heading.set(velocity.x, 0.0f, velocity.z);
            if (heading.lengthSquared() > MIN_HEADING_SQUARED) {
                armGoAround(position, heading.normalize());
            }
        }

        if (stuckTimer > STUCK_POP_THRESHOLD) {
            if (motion.blockedVertically()) {
                velocity.x = -velocity.x;
                velocity.z = -velocity.z;
            } else {
                velocity.y = tuning.climbSpeed() * STUCK_POP_FACTOR;
            }
        }
        flyer.setVelocity(velocity);
    }

    /**
     * Probes a few columns along the direction of travel, recording the altitude the terrain there
     * demands and — when there is no route to trust — arming a side-step around anything that
     * cannot be out-climbed before the flyer reaches it.
     */
    private void scanAhead(Vector3dc target, float speed, boolean routing) {
        Vector3d position = flyer.getPosition();
        heading.set((float) (target.x() - position.x), 0.0f, (float) (target.z() - position.z));
        if (heading.lengthSquared() < MIN_HEADING_SQUARED) {
            terrainFloor = Double.NEGATIVE_INFINITY;
            return;
        }
        heading.normalize();

        float clearance = tuning.clearance() + load;
        double floor = Double.NEGATIVE_INFINITY;
        double nearestPeak = Double.NEGATIVE_INFINITY;
        float nearestDistance = 0.0f;
        for (int i = 1; i <= LOOKAHEAD_SAMPLES; i++) {
            float distance = tuning.lookahead() * i / LOOKAHEAD_SAMPLES;
            double peak = peakAt(position, heading, distance);
            if (peak != Double.NEGATIVE_INFINITY) {
                floor = Math.max(floor, peak + clearance);
                if (nearestPeak == Double.NEGATIVE_INFINITY) {
                    nearestPeak = peak;
                    nearestDistance = distance;
                }
            }
        }
        terrainFloor = floor;

        // A route already knows how to get round this; a second opinion swerving at the same time
        // would just fight it.
        if (!routing && nearestPeak != Double.NEGATIVE_INFINITY) {
            // Climb capacity over the remaining gap ≈ distance × (climb rate / forward speed).
            double climbNeeded = (nearestPeak + clearance) - position.y;
            float climbBudget = nearestDistance * (tuning.climbSpeed() / Math.max(0.1f, speed));
            if (climbNeeded > climbBudget) {
                armGoAround(position, heading);
            }
        }
    }

    /** Probes one column to each side and arms a side-step toward the clearer one. */
    private void armGoAround(Vector3dc position, Vector3f forward) {
        double leftPeak = peakAt(position, rotateY(new Vector3f(forward), GO_AROUND_DEG), tuning.lookahead());
        double rightPeak = peakAt(position, rotateY(new Vector3f(forward), -GO_AROUND_DEG), tuning.lookahead());

        // The lower peak is the better side (NEGATIVE_INFINITY means clear); ties favour left.
        lateralBiasSign = leftPeak <= rightPeak ? 1 : -1;
        lateralBiasTimer = GO_AROUND_DURATION;
    }

    /** The highest terrain across the flyer's span, {@code distance} blocks off along {@code forward}. */
    private double peakAt(Vector3dc position, Vector3f forward, float distance) {
        double x = position.x() + forward.x * distance;
        double z = position.z() + forward.z * distance;
        double peak = FrozenAirProbe.columnPeak(flyer.getWorld(), x, z, position.y());
        float side = tuning.halfSpan();
        if (side > 0.0f) {
            peak = Math.max(peak, Math.max(
                    FrozenAirProbe.columnPeak(flyer.getWorld(), x - forward.z * side, z + forward.x * side, position.y()),
                    FrozenAirProbe.columnPeak(flyer.getWorld(), x + forward.z * side, z - forward.x * side, position.y())));
        }
        return peak;
    }

    /** Rotates a horizontal direction about Y, in place. */
    private static Vector3f rotateY(Vector3f direction, float degrees) {
        double radians = Math.toRadians(degrees);
        float cos = (float) Math.cos(radians);
        float sin = (float) Math.sin(radians);
        float x = direction.x * cos - direction.z * sin;
        float z = direction.x * sin + direction.z * cos;
        return direction.set(x, 0.0f, z);
    }
}
