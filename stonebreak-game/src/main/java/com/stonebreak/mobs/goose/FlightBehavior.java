package com.stonebreak.mobs.goose;

import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.mobs.entities.ai.behavior.AiContext;
import com.stonebreak.mobs.entities.ai.behavior.Behavior;
import com.stonebreak.mobs.entities.ai.nav.AirPathAgent;
import com.stonebreak.mobs.entities.ai.nav.AirProbe;
import com.stonebreak.mobs.entities.ai.nav.GroundProbe;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/**
 * A goose's whole flight: taking off, cruising in formation or alone, and coming back down.
 *
 * <p>The phases are internal rather than four separate behaviours because they are not independent
 * — they share a flock, a destination and a cruise altitude, and no scheduler could sensibly
 * interleave them. Once a goose is airborne this behaviour owns it until touchdown, which is also
 * what makes {@link Goose#isSelfPropelled()} a simple question.
 *
 * <p>Two things start a flight: the migration timer coming due, or spotting a passing formation
 * worth joining. Joining is allowed even with the player close by — leaving the ground is a fine
 * escape — while leading a migration is not, so a panicking goose flees on foot as it used to.
 */
public final class FlightBehavior implements Behavior {

    /** Above fleeing: a goose would rather leave the ground than run. */
    private static final int PRIORITY = 15;

    private static final float CRUISE_ALT_ABOVE_GROUND = 45.0f;
    private static final float SLOT_ARRIVE = 1.5f;
    private static final float DEST_ARRIVE_XZ = 8.0f;

    /** Sub-visual float-precision guard, not a safety margin. */
    private static final float TOUCHDOWN_EPSILON = 0.02f;

    /**
     * Water touchdown tolerance. Water landings have no collision backstop — flight collision
     * treats water as passable — so this is the only stop signal; any residual gap is smoothed away
     * by the floating behaviour's spring to the surface.
     */
    private static final float WATER_LANDING_CLEAR = 0.5f;

    /**
     * How close to the flight direction the goose must be pointing before it leaves the ground, and
     * how long it may spend getting there. The timeout only exists so a goose that somehow cannot
     * settle on a heading still takes off — at {@code GROUND_TURN_SPEED} a full about-face is under
     * a second, so it is slack, not a budget.
     */
    private static final float TAKEOFF_ALIGN_DEGREES = 12.0f;
    private static final float ORIENT_TIMEOUT = 2.0f;

    /**
     * Blocks of straight-up climb before a launching goose starts translating.
     *
     * <p>This is what replaced the old "phase through terrain for a second" hack. Going up first
     * and outward second is both what a bird does and what makes collision safe to leave on: the
     * failure the hack was hiding was a goose accelerating to full flight speed while still at
     * ground level, which on any rising ground means flying straight into the hill it launched
     * from. Climb clear, then fly.
     */
    private static final float TAKEOFF_LIFT_CLEARANCE = 3.0f;

    /**
     * How far around the launch point the lift looks for treetops it has to clear, and how far above
     * the highest of them it goes before translating. A goose taking off at the edge of a wood climbs
     * at one block per two flown, which meets the next crown along long before it clears it; lifting
     * above the local canopy first is what makes the climb-out safe.
     */
    private static final int TAKEOFF_COVER_RADIUS = 3;
    private static final float TAKEOFF_COVER_MARGIN = 1.5f;
    /**
     * The most the vertical lift will climb for nearby cover. Trees fit well inside it; a cliff
     * beside the launch does not, and is the air route's business rather than a reason to rise a
     * hundred blocks on the spot.
     */
    private static final float TAKEOFF_MAX_LIFT = 16.0f;

    /** How fast a goose threads its way out from under cover: a careful flutter, not a dash. */
    private static final float ESCAPE_SPEED = 3.0f;
    /** A way out that takes longer than this was not a way out; the goose comes down instead. */
    private static final float ESCAPE_TIMEOUT = 12.0f;
    /** Escapes allowed per flight before the goose gives up on this one and lands. */
    private static final int MAX_ESCAPES = 3;
    /**
     * Seconds of being held by a solid, while under cover, before an airborne goose stops pushing
     * and looks for the way out. Long enough that brushing a leaf in passing does not trigger it.
     */
    private static final float COVERED_STUCK_SECONDS = 0.6f;

    /** Horizontal speed of the move over to a better landing site, and how close counts as over it. */
    private static final float LANDING_APPROACH_SPEED = 5.0f;
    private static final float LANDING_SITE_REACH = 1.0f;

    /**
     * Backstop on the climb-out. A goose that launches into a cave never reaches cruise and never
     * meets a ceiling square-on; without this it would climb at the roof forever.
     */
    private static final float TAKEOFF_TIMEOUT = 20.0f;

    private static final float MIGRATE_MIN_COOLDOWN = 25.0f;
    private static final float MIGRATE_MAX_COOLDOWN = 60.0f;
    private static final float MIGRATE_MIN_DISTANCE = 300.0f;
    private static final float MIGRATE_MAX_DISTANCE = 600.0f;
    private static final float JOIN_RADIUS = 70.0f;
    private static final float JOIN_SCAN_INTERVAL = 1.5f;
    private static final float JOIN_PROBABILITY = 0.6f;
    private static final int FLOCK_MAX_SIZE = 8;

    /** Seconds a goose stays grounded after touchdown before it may join or lead again. */
    private static final float SETTLE_COOLDOWN = 8.0f;

    /** A migration is not led while the player is this close; the goose flees on foot instead. */
    private static final float MIGRATE_PLAYER_CLEARANCE = 11.0f;

    private enum Phase {
        /** Still on the ground, turning to face the way the flight is about to go. */
        ORIENTING,
        /**
         * Under cover — a canopy, a branch, an overhang — and threading out through the free cells
         * to the nearest open sky before climbing. Airborne, low and slow.
         */
        ESCAPING,
        /** Climbing to cruise altitude. */
        TAKEOFF,
        /** Airborne member of a V formation. */
        FORMATION,
        /** Airborne alone, heading for the destination. */
        FREE_FLY,
        /** Descending to ground or water. */
        LANDING
    }

    private final Goose goose;
    private final FlightSteering flight;

    private Phase phase = Phase.ORIENTING;
    private boolean airborne;
    private GooseFlock flock;
    private GooseFlock pendingJoin;

    /** Seconds spent turning on the spot before launch. */
    private float orientTimer;
    /** Seconds spent climbing out, against {@link #TAKEOFF_TIMEOUT}. */
    private float takeoffTimer;
    /** Y the straight-up part of the launch is climbing to. */
    private double liftTargetY;
    /** Whether the launch is still in its vertical-only stage. */
    private boolean liftingOff;

    /** The way out from under cover, while {@link Phase#ESCAPING}. */
    private final OpenSkyEscape escape = new OpenSkyEscape();
    private float escapeTimer;
    private int escapesThisFlight;
    /** Seconds the goose has been held by a solid while airborne; decays when it is moving freely. */
    private float blockedTimer;

    /** Where a landing is heading, when the column below was a tree. */
    private final Vector3d landingSite = new Vector3d();
    private boolean hasLandingSite;
    private boolean landingSiteChosen;

    private final Vector3d destination = new Vector3d();
    /** Scratch for the route's current waypoint; reused every tick. */
    private final Vector3d routeTarget = new Vector3d();
    /** Scratch for the escape route's current waypoint. */
    private final Vector3d escapeTarget = new Vector3d();
    private float migrateCooldown;
    private float joinScanTimer;
    private float settleCooldown;

    FlightBehavior(Goose goose, FlightSteering flight) {
        this.goose = goose;
        this.flight = flight;
        // Jitter the first migration and join scan so a flock spawned together does not all take
        // off on the same tick.
        this.migrateCooldown = MIGRATE_MIN_COOLDOWN
                + (float) (goose.random().nextDouble() * (MIGRATE_MAX_COOLDOWN - MIGRATE_MIN_COOLDOWN));
        this.joinScanTimer = (float) (goose.random().nextDouble() * JOIN_SCAN_INTERVAL);
    }

    /** Whether the goose is off the ground — drives its physics mode. */
    public boolean isAirborne() {
        return airborne;
    }

    /**
     * The air route this goose is flying, for the debug overlay. Only a flock leader or a lone
     * flyer plans one; wingmen hold slots on the leader's trail and route implicitly through it.
     */
    public AirPathAgent route() {
        return flight.route();
    }

    // ── Behavior ─────────────────────────────────────────────────────────────

    @Override
    public int priority() {
        return PRIORITY;
    }

    @Override
    public EnumSet<Flag> flags() {
        return EnumSet.of(Flag.MOVE);
    }

    /** A goose working up to a launch is flapping on the ground, not yet flying. */
    @Override
    public MobBehaviorState animationState() {
        return phase == Phase.ORIENTING ? MobBehaviorState.WING_FLAP : MobBehaviorState.FLYING;
    }

    @Override
    public String debugName() {
        return "Flight:" + phase;
    }

    /**
     * Also where the grounded timers advance: {@code canStart} is the one hook called every tick
     * while the behaviour is not running, which is exactly when a migration cooldown should be
     * counting down.
     */
    @Override
    public boolean canStart(AiContext context) {
        float deltaTime = context.deltaTime();
        migrateCooldown -= deltaTime;
        settleCooldown -= deltaTime;
        joinScanTimer -= deltaTime;

        if (settleCooldown > 0.0f) {
            return false;
        }

        if (joinScanTimer <= 0.0f) {
            joinScanTimer = JOIN_SCAN_INTERVAL;
            GooseFlock nearby = findJoinableFlock();
            if (nearby != null && context.random().nextFloat() < JOIN_PROBABILITY) {
                pendingJoin = nearby;
                return true;
            }
        }

        return migrateCooldown <= 0.0f
                && context.distanceToNearestPlayer() > MIGRATE_PLAYER_CLEARANCE
                && !overWater();
    }

    /** Also true while still on the ground orienting — the goose is committed to the flight. */
    @Override
    public boolean shouldContinue(AiContext context) {
        return airborne || phase == Phase.ORIENTING;
    }

    @Override
    public void start(AiContext context) {
        flight.reset();
        if (pendingJoin != null) {
            joinFlock(pendingJoin);
            pendingJoin = null;
        } else {
            leadMigration(context);
        }
        // Point the right way before leaving the ground; `airborne` stays false so the goose keeps
        // its normal ground physics and simply pivots on the spot.
        phase = Phase.ORIENTING;
        airborne = false;
        orientTimer = 0.0f;
        escapesThisFlight = 0;
        blockedTimer = 0.0f;
        landingSiteChosen = false;
        hasLandingSite = false;
    }

    @Override
    public void tick(AiContext context, float deltaTime) {
        switch (phase) {
            case ORIENTING -> tickOrienting(deltaTime);
            case ESCAPING -> tickEscaping(deltaTime);
            case TAKEOFF -> tickTakeoff(deltaTime);
            case FORMATION -> tickFormation(deltaTime);
            case FREE_FLY -> tickFreeFly(deltaTime);
            case LANDING -> tickLanding(deltaTime);
        }

        if (phase == Phase.ESCAPING) {
            // The escape route is the recovery; the generic one would push it up into the leaves.
            return;
        }
        if (escapeIfPinnedUnderCover(deltaTime)) {
            return;
        }
        // Last word: read this tick's collision flags and un-pin a goose the flight collision slid
        // into a wall. Followers and climbers included.
        flight.applyStuckRecovery(deltaTime);
    }

    @Override
    public void stop(AiContext context) {
        leaveFlock();
        // A landed goose has no business holding a search in flight, or a route through the sky.
        flight.releaseRoute();
        escape.clear();
        airborne = false;
        liftingOff = false;
        migrateCooldown = randomMigrateCooldown(context);
        settleCooldown = SETTLE_COOLDOWN;
    }

    @Override
    public void onDamaged(AiContext context, float damage) {
        // Being hurt on the ground is a reason to run, not to migrate — hold off the next flight.
        if (!airborne) {
            migrateCooldown = Math.max(migrateCooldown, SETTLE_COOLDOWN);
        }
    }

    // ── Phases ───────────────────────────────────────────────────────────────

    /**
     * On the ground, turning to face the way the flight is about to go.
     *
     * <p>The route is planned here too, which is the reason this phase is worth its own tick rather
     * than being folded into the first moments of the climb: by the time the goose leaves the
     * ground the search has landed, so it lifts off already pointing along its first leg instead of
     * pointing at the destination and correcting once airborne.
     */
    private void tickOrienting(float deltaTime) {
        orientTimer += deltaTime;
        flight.stopHorizontal(); // pivot on the spot; ground physics still holds it down

        float yawError = flight.faceFlightDirection(destination, deltaTime);
        if (yawError <= TAKEOFF_ALIGN_DEGREES || orientTimer >= ORIENT_TIMEOUT) {
            beginTakeoff();
        }
    }

    /**
     * Leaves the ground — straight up when the sky above is open, and out from under the cover first
     * when it is not. A goose that cannot find a way out within the escape volume stays on the
     * ground: it is shut in, and pressing into the leaves above would be the old bug again.
     */
    private void beginTakeoff() {
        airborne = true;
        takeoffTimer = 0.0f;
        if (isCovered()) {
            if (!beginEscape()) {
                // Shut in. It never left the ground, so abandon the flight exactly as a cancelled
                // launch does: with `airborne` false, shouldContinue ends the behaviour this tick.
                airborne = false;
                phase = Phase.LANDING;
            }
            return;
        }
        beginLift();
    }

    /** The vertical part of the launch, from wherever the goose is now, to above the local cover. */
    private void beginLift() {
        phase = Phase.TAKEOFF;
        liftingOff = true;
        takeoffTimer = 0.0f;
        Vector3d position = goose.getPosition();
        double coverTop = AirProbe.localCoverTop(goose.getWorld(), position, TAKEOFF_COVER_RADIUS);
        double lift = Math.max(TAKEOFF_LIFT_CLEARANCE, coverTop + TAKEOFF_COVER_MARGIN - position.y);
        liftTargetY = position.y + Math.min(lift, TAKEOFF_MAX_LIFT);
    }

    /**
     * Plans a way out from under cover and starts flying it.
     *
     * @return false when there is none (or the flight has used up its escapes) — the caller lands
     */
    private boolean beginEscape() {
        if (escapesThisFlight >= MAX_ESCAPES) {
            return false;
        }
        escapesThisFlight++;
        if (!escape.plan(goose.getWorld(), goose.getPosition())) {
            return false;
        }
        phase = Phase.ESCAPING;
        airborne = true;
        liftingOff = false;
        escapeTimer = 0.0f;
        blockedTimer = 0.0f;
        return true;
    }

    /**
     * Threads out along the escape route at a flutter, then lifts. Takes the goose from wherever it
     * was stuck — on the ground under a tree, or pinned in the air against the underside of one — to
     * a cell with open sky above it.
     */
    private void tickEscaping(float deltaTime) {
        escapeTimer += deltaTime;
        if (escapeTimer > ESCAPE_TIMEOUT) {
            escape.clear();
            beginLanding();
            return;
        }
        if (escape.target(goose.getPosition(), escapeTarget)) {
            flight.steerTo(escapeTarget, ESCAPE_SPEED, deltaTime);
            return;
        }
        // Out from under. Settle the drift and climb from here.
        Vector3f velocity = goose.getVelocity();
        velocity.set(0.0f);
        goose.setVelocity(velocity);
        if (isCovered()) {
            // The search's idea of open sky and the column probe at the body's exact position can
            // disagree at the edge of a crown; try again from here rather than lift into it.
            if (!beginEscape()) {
                beginLanding();
            }
            return;
        }
        beginLift();
    }

    /**
     * An airborne goose held against a solid with cover overhead is under a tree, and no amount of
     * climbing or reversing frees it — that loop is what used to leave geese hanging in canopies
     * for good. After a moment of it, find the way out; failing that, come down.
     *
     * @return whether this tick was handed to an escape or a landing
     */
    private boolean escapeIfPinnedUnderCover(float deltaTime) {
        if (!airborne || phase == Phase.LANDING) {
            blockedTimer = 0.0f;
            return false;
        }
        boolean held = goose.wasFlightBlockedHorizontally() || goose.wasFlightBlockedVertically();
        blockedTimer = held ? blockedTimer + deltaTime : Math.max(0.0f, blockedTimer - deltaTime);
        if (blockedTimer < COVERED_STUCK_SECONDS || !isCovered()) {
            return false;
        }
        blockedTimer = 0.0f;
        if (!beginEscape()) {
            beginLanding();
        }
        return true;
    }

    private boolean isCovered() {
        return OpenSkyEscape.isCovered(goose.getWorld(), goose.getPosition(), goose.getHeight());
    }

    private void tickTakeoff(float deltaTime) {
        takeoffTimer += deltaTime;
        Vector3d position = goose.getPosition();
        Vector3f velocity = goose.getVelocity();
        velocity.y = FlightSteering.CLIMB_SPEED;

        // The route is advanced every tick of the climb, so it is current the moment the goose
        // starts translating — and so a takeoff into a hillside is planned around rather than flown
        // into. Nothing here disables collision: the goose is a solid body from the first frame.
        Vector3d target = flight.routeTarget(destination, deltaTime, routeTarget);

        boolean wasLifting = liftingOff;
        if (liftingOff && goose.wasFlightBlockedVertically() && isCovered()) {
            // Something overhead the launch did not see (or that grew there): go round it, not
            // sideways under it.
            if (!beginEscape()) {
                beginLanding();
            }
            return;
        }
        if (liftingOff && (position.y >= liftTargetY || goose.wasFlightBlockedVertically())) {
            liftingOff = false;
        }

        if (liftingOff) {
            // Straight up, out of the terrain it launched from. Full flight speed at ground level
            // is what used to drive geese into rising ground.
            velocity.x = 0.0f;
            velocity.z = 0.0f;
        } else {
            Vector3f toTarget = com.stonebreak.util.Positions.offset(position, target);
            toTarget.y = 0.0f;
            if (toTarget.lengthSquared() > 0.01f) {
                toTarget.normalize();
                // Keep turning through the climb: the pre-launch pivot only aimed at the route's
                // first leg, and a climb-out lasts long enough for the route to bend away from it.
                flight.faceTravel(toTarget, deltaTime);
                velocity.x = toTarget.x * FlightSteering.MAX_FLY_SPEED;
                velocity.z = toTarget.z * FlightSteering.MAX_FLY_SPEED;
            }
        }
        goose.setVelocity(velocity);

        // At cruise, or a ceiling stopped a climb that is already translating: start cruising so
        // the goose steers out horizontally instead of grinding up into the block. A ceiling met
        // during the vertical lift is handled above by ending the lift, not the takeoff — that is
        // a goose under a canopy, which needs to scoot out from under it, not give up climbing.
        // `wasLifting`, not `liftingOff`: a ceiling met during the lift ends the lift on this very
        // tick, and reading the post-update flag would then read that same ceiling as "stopped a
        // translating climb" and abandon the takeoff — turning the canopy case back into the bug it
        // is meant to fix. Only a ceiling met while already translating ends the climb-out.
        boolean ceilingWhileTranslating = !wasLifting && goose.wasFlightBlockedVertically();
        if (ceilingWhileTranslating && isCovered()) {
            // Climbing out sideways took it in under a crown. Cruising from here is what used to
            // strand geese in the leaves — the route has no start cell inside a tree.
            if (!beginEscape()) {
                beginLanding();
            }
            return;
        }
        if (position.y >= flight.cruiseAltitude() || ceilingWhileTranslating
                || takeoffTimer >= TAKEOFF_TIMEOUT) {
            phase = flock != null ? Phase.FORMATION : Phase.FREE_FLY;
            liftingOff = false;
            if (flock != null && !flock.isLeader(goose)) {
                // A wingman routes through its leader's trail from here on, so it has no use for a
                // route of its own — and holding one would keep a search in flight for nobody.
                flight.releaseRoute();
            }
        }
    }

    private void tickFormation(float deltaTime) {
        if (flock == null || flock.isEmpty()) {
            phase = Phase.FREE_FLY;
            return;
        }

        if (flock.isLeader(goose)) {
            // Lay down the trail first: the wingmen behind hold slots on the line actually flown,
            // and this tick's position is the newest part of it.
            flock.recordLeaderTrail(goose.getPosition());
            Vector3d target = flock.getDestination();
            flight.steerAlongRoute(target, flock.getCruiseSpeed(), deltaTime);
            if (horizontalDistance(goose.getPosition(), target) < DEST_ARRIVE_XZ) {
                beginFlockLanding();
            }
            return;
        }

        // Follower: sprint to close a big gap, ease toward cruise as the slot nears, and only match
        // the leader's speed once actually lined up — otherwise the gap never closes.
        //
        // The slot is resolved against the terrain before it is flown at: in open sky it is the
        // formation's V, and in a pass it collapses toward the leader's own trail, which is the one
        // line through the gap that is known to be clear.
        Vector3dc slot = flight.resolveFormationSlot(
                flock.slotTargetFor(goose), flock.spineTargetFor(goose));
        float distance = goose.distanceTo(slot);
        float cruise = flock.getCruiseSpeed();
        float speed;
        if (distance > SLOT_ARRIVE * 2.0f) {
            speed = FlightSteering.MAX_FLY_SPEED;
        } else if (distance > SLOT_ARRIVE * 0.5f) {
            float closing = (distance - SLOT_ARRIVE * 0.5f) / (SLOT_ARRIVE * 1.5f);
            speed = cruise + closing * (FlightSteering.MAX_FLY_SPEED - cruise);
        } else {
            speed = cruise;
        }
        flight.steerTo(slot, speed, deltaTime);
    }

    private void tickFreeFly(float deltaTime) {
        flight.steerAlongRoute(destination, FlightSteering.CRUISE_FLY_SPEED, deltaTime);
        if (horizontalDistance(goose.getPosition(), destination) < DEST_ARRIVE_XZ) {
            beginLanding();
        }
    }

    private void tickLanding(float deltaTime) {
        Vector3d position = goose.getPosition();
        Vector3f velocity = goose.getVelocity();

        double groundY = GroundProbe.groundLevel(goose.getWorld(), position.x, position.z, position.y);
        double waterY = GroundProbe.waterSurface(goose.getWorld(), position.x, position.y, position.z);

        if (!landingSiteChosen) {
            landingSiteChosen = true;
            hasLandingSite = LandingSite.find(goose.getWorld(), position, landingSite);
        }

        float siteDistance = hasLandingSite ? horizontalDistance(position, landingSite) : 0.0f;
        if (hasLandingSite && siteDistance > LANDING_SITE_REACH) {
            // The column below is a tree. Hold height and move over to the clearing first, then come
            // straight down into it — descending on the way would clip the crowns it is avoiding.
            Vector3f toSite = com.stonebreak.util.Positions.offset(position, landingSite);
            toSite.y = 0.0f;
            toSite.normalize();
            float speed = Math.min(LANDING_APPROACH_SPEED, siteDistance * 2.0f);
            flight.faceTravel(toSite, deltaTime);
            velocity.x = toSite.x * speed;
            velocity.z = toSite.z * speed;
            // Level flight, unless a crown is in the way of the move, in which case go over it.
            velocity.y = goose.wasFlightBlockedHorizontally() ? FlightSteering.CLIMB_SPEED : 0.0f;
            goose.setVelocity(velocity);
            return;
        }

        velocity.y = -FlightSteering.DESCEND_SPEED;
        velocity.x *= 0.92f; // bleed off horizontal speed as it settles
        velocity.z *= 0.92f;
        goose.setVelocity(velocity);

        // Flight collision already snaps the goose flush onto a solid surface the instant its
        // descent step would cross into one, so this fires at true zero clearance.
        boolean landedOnBlock = goose.wasFlightBlockedVertically() && velocity.y <= 0.0f;

        // Backstop bounded by exactly one tick of descent, so it can only fire when the goose is
        // within a physics step of the surface — for the cases the column scan catches and the
        // collision shape might not, such as partial-height blocks.
        float groundClearance = FlightSteering.DESCEND_SPEED * deltaTime + TOUCHDOWN_EPSILON;
        boolean overGround = groundY != Double.NEGATIVE_INFINITY
                && (position.y - groundY) <= groundClearance;
        boolean overWaterSurface = waterY != Double.NEGATIVE_INFINITY
                && (position.y - waterY) <= WATER_LANDING_CLEAR;

        if (landedOnBlock || overGround || overWaterSurface) {
            velocity.y = 0.0f;
            goose.setVelocity(velocity);
            airborne = false; // shouldContinue ends the behaviour, and stop() does the cleanup
        }
    }

    // ── Flock ────────────────────────────────────────────────────────────────

    private void leadMigration(AiContext context) {
        Vector3d position = goose.getPosition();
        float angle = context.random().nextFloat() * (float) (Math.PI * 2.0);
        float distance = context.randomBetween(MIGRATE_MIN_DISTANCE, MIGRATE_MAX_DISTANCE);

        // Never above the build limit: the air route's ceiling is just under MAX_Y.
        double cruiseAltitude = Math.min(position.y + CRUISE_ALT_ABOVE_GROUND, WorldConfiguration.MAX_Y - 4.0);
        flight.setCruiseAltitude(cruiseAltitude);
        destination.set(
                position.x + Math.cos(angle) * distance,
                cruiseAltitude,
                position.z + Math.sin(angle) * distance);

        flock = new GooseFlock(goose, destination, FlightSteering.CRUISE_FLY_SPEED);
    }

    private void joinFlock(GooseFlock target) {
        target.join(goose);
        flock = target;
        destination.set(target.getDestination());
        flight.setCruiseAltitude(destination.y);
    }

    private void beginFlockLanding() {
        if (flock == null) {
            beginLanding();
            return;
        }
        // Mark the flock landing so no grounded goose joins a formation already descending — that
        // was the source of the endless takeoff/land bounce.
        flock.markLanding();
        for (Goose member : flockMembers()) {
            member.flight().requestLanding();
        }
    }

    /** Asks this goose to begin descending; called by its flock leader. */
    void requestLanding() {
        if (phase == Phase.ORIENTING) {
            // It never left the ground, so there is nothing to descend. Abandoning the flight is
            // the honest answer — and with `airborne` already false, shouldContinue ends the
            // behaviour on this tick and stop() does the cleanup.
            phase = Phase.LANDING;
            return;
        }
        if (airborne && phase != Phase.LANDING) {
            escape.clear();
            beginLanding();
        }
    }

    /** Starts the descent; where to touch down is chosen on its first tick. */
    private void beginLanding() {
        phase = Phase.LANDING;
        landingSiteChosen = false;
        hasLandingSite = false;
        liftingOff = false;
    }

    private void leaveFlock() {
        if (flock != null) {
            flock.leave(goose);
            flock = null;
        }
    }

    private List<Goose> flockMembers() {
        List<Goose> members = new ArrayList<>();
        EntityManager entities = entityManager();
        if (entities == null || flock == null) {
            return members;
        }
        for (Entity entity : entities.getEntitiesByType(EntityType.GOOSE)) {
            if (entity instanceof Goose other && other.flight().flock == flock) {
                members.add(other);
            }
        }
        return members;
    }

    /** The nearest airborne formation with room, within the join radius, or null. */
    private GooseFlock findJoinableFlock() {
        EntityManager entities = entityManager();
        if (entities == null) {
            return null;
        }
        Vector3d position = goose.getPosition();
        GooseFlock best = null;
        float bestDistance = Float.MAX_VALUE;

        for (Entity entity : entities.getEntitiesByType(EntityType.GOOSE)) {
            if (!(entity instanceof Goose other) || other == goose) {
                continue;
            }
            FlightBehavior otherFlight = other.flight();
            GooseFlock candidate = otherFlight.flock;
            if (candidate == null || candidate == flock || !otherFlight.isAirborne()) {
                continue;
            }
            if (candidate.isLanding() || candidate.size() >= FLOCK_MAX_SIZE) {
                continue;
            }
            float distance = horizontalDistance(position, other.getPosition());
            if (distance <= JOIN_RADIUS && distance < bestDistance) {
                bestDistance = distance;
                best = candidate;
            }
        }
        return best;
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private boolean overWater() {
        return GroundProbe.waterSurface(goose.getWorld(), goose.getX(), goose.getY(), goose.getZ())
                != Double.NEGATIVE_INFINITY;
    }

    private EntityManager entityManager() {
        return goose.getWorld() != null ? goose.getWorld().getEntityManager() : null;
    }

    private static float randomMigrateCooldown(AiContext context) {
        return context.randomBetween(MIGRATE_MIN_COOLDOWN, MIGRATE_MAX_COOLDOWN);
    }

    private static float horizontalDistance(Vector3dc a, Vector3dc b) {
        double dx = a.x() - b.x();
        double dz = a.z() - b.z();
        return (float) Math.sqrt(dx * dx + dz * dz);
    }
}
