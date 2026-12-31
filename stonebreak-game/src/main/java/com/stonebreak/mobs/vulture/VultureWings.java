package com.stonebreak.mobs.vulture;

import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.mobs.entities.ai.nav.AirProbe;
import com.stonebreak.mobs.entities.ai.nav.AirSteering;
import com.stonebreak.mobs.entities.ai.nav.AirborneMotion;
import com.stonebreak.mobs.entities.ai.nav.Steering;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

/**
 * How a vulture flies: circling, crossing its ground, diving, and getting off the ground and out of
 * tight spots. {@link VultureHuntBehavior} says where to; every call here is one tick of it.
 *
 * <p>It never flies out of the known world: a bird over terrain that is not loaded is frozen where it
 * is, with whatever it carries, so it turns back or waits instead.
 */
final class VultureWings {

    /** A launch rises straight up this far at least, and over anything this near, before it moves off. */
    private static final float MIN_LIFT = 3f;
    private static final float MAX_LIFT = 16f;
    private static final int LIFT_COVER_RADIUS = 3;
    private static final float LIFT_MARGIN = 1.5f;

    /** How far round its circle it aims: enough to turn smoothly, not so far that it cuts across. */
    private static final double CIRCLE_LEAD = Math.toRadians(50);

    /** This far below the height it wants, it goes slower over the ground and so climbs more steeply. */
    private static final float STEEP_CLIMB_BELOW = 3f;
    private static final float STEEP_CLIMB_FACTOR = 0.5f;

    /** Its speed on the way to a point close by, per block left: slow enough that it can turn onto it. */
    private static final float APPROACH_RATE = 1.2f;

    /** How far ahead the world must be known for it to fly on. */
    private static final int[] KNOWN_AHEAD = {4, 12};

    /** Held against something under cover for this long, it goes back to the last open sky it saw. */
    private static final float PINNED_SECONDS = 1f;
    private static final float BACK_OUT_SECONDS = 2f;
    private static final float BACK_OUT_SPEED = 4f;

    /** Climbing faster than this takes flapping; it goes on a moment after, and now and then when level. */
    private static final float FLAP_CLIMB_RATE = 1f;
    private static final float FLAP_SECONDS = 1.5f;
    private static final float GLIDE_MAX_SECONDS = 8f;

    private final LivingEntity bird;
    private final AirborneMotion motion;
    private final AirSteering steering;
    /** Which way round it circles: 1 or -1. */
    private int spin = 1;

    private boolean airborne;
    private boolean lifting;
    private double liftTo;

    /** Where it turns to when the way it is going leaves the known world. */
    private final Vector3d haven = new Vector3d();
    private final Vector3d openSky = new Vector3d();
    private boolean openSkySeen;
    private float pinnedFor;
    private float backOutFor;
    private float flapFor;
    private float glidedFor;

    private final Vector3d target = new Vector3d();
    private final Vector3f direction = new Vector3f();

    VultureWings(LivingEntity bird, Steering body) {
        this.bird = bird;
        this.motion = new AirborneMotion(bird);
        this.steering = new AirSteering(bird, motion, body, VultureTuning.WINGS);
    }

    boolean airborne() {
        return airborne;
    }

    /** One tick of motion from the velocity set last tick. */
    void move(float deltaTime) {
        motion.move(deltaTime);
        if (bird.getVelocity().y > FLAP_CLIMB_RATE) {
            flapFor = FLAP_SECONDS;
        } else if (glidedFor >= GLIDE_MAX_SECONDS) {
            flapFor = FLAP_SECONDS;
        }
        flapFor -= deltaTime;
        glidedFor = flapFor > 0f ? 0f : glidedFor + deltaTime;
    }

    /** Flapping or on still wings. */
    MobBehaviorState gait() {
        return flapFor > 0f ? MobBehaviorState.FLYING : MobBehaviorState.GLIDING;
    }

    boolean blocked() {
        return motion.blockedHorizontally() || motion.blockedVertically();
    }

    /** Whether it touched the ground (or a ceiling) on the last move. */
    boolean touched() {
        return motion.blockedVertically();
    }

    boolean fits(Vector3dc position) {
        return motion.fits(position);
    }

    void setHaven(Vector3dc point) {
        haven.set(point);
    }

    /** What it carries hangs this far below its feet; 0 for nothing. */
    void setLoad(float hangingBlocks) {
        steering.setLoad(hangingBlocks);
    }

    // ─── Off the ground and back ─────────────────────────────────────────────

    /** Leaves the ground; nothing when it is in the air already. */
    void takeOff() {
        if (!airborne) {
            airborne = true;
            steering.reset();
            liftOff();
        }
    }

    /** Rises straight up, clear of what stands around, before anything else it is told to do. */
    void liftOff() {
        Vector3d position = bird.getPosition();
        double cover = AirProbe.localCoverTop(bird.getWorld(), position, LIFT_COVER_RADIUS);
        lifting = true;
        liftTo = position.y + Math.clamp(cover + LIFT_MARGIN - position.y, MIN_LIFT, MAX_LIFT);
        flapFor = FLAP_SECONDS; // from the first beat, not once it is already climbing
        motion.clearContacts();
    }

    /** Stands where it is. */
    void land() {
        airborne = false;
        lifting = false;
        backOutFor = 0f;
        hover();
        motion.clearContacts();
        steering.releaseRoute();
    }

    // ─── Manoeuvres ──────────────────────────────────────────────────────────

    /** Takes the circle round {@code centre} whichever way round it is already heading. */
    void joinCircle(Vector3dc centre) {
        Vector3f forward = bird.getForwardDirection();
        double cross = (bird.getX() - centre.x()) * forward.z - (bird.getZ() - centre.z()) * forward.x;
        spin = cross >= 0 ? 1 : -1;
    }

    /** Writes the centre of the circle it is already on if it just starts to turn, one way or the other. */
    void circleFromHere(float radius, Vector3d centre) {
        spin = bird.random().nextDouble() < 0.5 ? 1 : -1;
        Vector3f forward = bird.getForwardDirection();
        centre.set(bird.getX() - forward.z * spin * radius, bird.getY(), bird.getZ() + forward.x * spin * radius);
    }

    /** Circles {@code centre} at {@code altitude}, coming in to it first when it is far off. */
    void orbit(Vector3dc centre, float radius, double altitude, float speed, float deltaTime) {
        if (gettingClear(deltaTime)) {
            return;
        }
        double angle = Math.atan2(bird.getZ() - centre.z(), bird.getX() - centre.x()) + spin * CIRCLE_LEAD;
        // Chasing a point ahead of it on a circle, it settles on a smaller one: this much smaller.
        double chased = radius / Math.cos(CIRCLE_LEAD);
        target.set(centre.x() + Math.cos(angle) * chased, altitude, centre.z() + Math.sin(angle) * chased);
        if (skyEndsToward(target)) {
            target.set(haven);
            if (skyEndsToward(target)) {
                hover();
                return;
            }
        }
        steering.setCruiseAltitude(altitude);
        steering.steerDirect(target, speed * bird.getMoveSpeedMultiplier(), deltaTime);
        settle(deltaTime);
    }

    /** Crosses country to above {@code destination} at {@code altitude}, round and over what is in the way. */
    void cruise(Vector3dc destination, double altitude, float speed, float deltaTime) {
        if (gettingClear(deltaTime)) {
            return;
        }
        if (skyEndsToward(destination)) {
            hover(); // until the terrain over there is loaded
            return;
        }
        target.set(destination.x(), altitude, destination.z());
        steering.setCruiseAltitude(altitude);
        float pace = speed * bird.getMoveSpeedMultiplier();
        if (bird.getY() < altitude - STEEP_CLIMB_BELOW) {
            pace *= STEEP_CLIMB_FACTOR;
        }
        steering.steerAlongRoute(target, pace, deltaTime);
        settle(deltaTime);
    }

    /** Flies straight to a point close by, slowing down as it gets there. */
    void glideTo(Vector3dc point, float speed, float deltaTime) {
        if (gettingClear(deltaTime)) {
            return;
        }
        float left = (float) Math.hypot(point.x() - bird.getX(), point.z() - bird.getZ());
        steering.steerTo(point, Math.min(speed * bird.getMoveSpeedMultiplier(), left * APPROACH_RATE), deltaTime);
        settle(deltaTime);
    }

    /** Stoops at {@code point} at full speed, wheeling into the dive; straight at it once it is close. */
    void dive(Vector3dc point, float deltaTime) {
        lifting = false;
        backOutFor = 0f;
        direction.set((float) (point.x() - bird.getX()), (float) (point.y() - bird.getY()),
                (float) (point.z() - bird.getZ()));
        float left = direction.length();
        if (left < 1e-3f) {
            hover();
            return;
        }
        // Never past the point within one tick.
        float speed = Math.min(VultureTuning.DIVE_SPEED * bird.getMoveSpeedMultiplier(),
                left / Math.max(deltaTime, 1e-3f));
        Vector3f velocity = new Vector3f(direction).mul(speed / left);
        direction.y = 0f;
        if (direction.lengthSquared() > 1e-4f) {
            steering.bank(direction.normalize(), VultureTuning.DIVE_TURN_SPEED, deltaTime);
            if (left > VultureTuning.DIVE_COMMIT) {
                float over = (float) Math.hypot(velocity.x, velocity.z);
                // Sinks no faster than it comes round, or it would be down before it faced its prey.
                velocity.set(direction.x * over, velocity.y * direction.length(), direction.z * over);
            }
        }
        bird.setVelocity(velocity);
    }

    /** Straight up. */
    void climb() {
        bird.setVelocity(new Vector3f(0f, VultureTuning.WINGS.climbSpeed(), 0f));
    }

    /** Straight down. */
    void sink() {
        lifting = false;
        bird.setVelocity(new Vector3f(0f, -VultureTuning.WINGS.descendSpeed(), 0f));
    }

    /** Hangs on its wings. */
    void hover() {
        bird.setVelocity(new Vector3f());
    }

    /**
     * Whether the world is not known a little way toward {@code point}: not loaded, or not yet. Asked
     * at the height it flies at, where a loaded column is known all the way up.
     */
    boolean skyEndsToward(Vector3dc point) {
        World world = bird.getWorld();
        if (world == null || world.mode() == null || world.mode() == World.Mode.DETACHED) {
            return false;
        }
        double dx = point.x() - bird.getX();
        double dz = point.z() - bird.getZ();
        double length = Math.hypot(dx, dz);
        if (length < 1e-3) {
            return false;
        }
        long y = (long) Math.floor(bird.getY());
        for (int ahead : KNOWN_AHEAD) {
            if (!world.isKnown((long) Math.floor(bird.getX() + dx / length * ahead), y,
                    (long) Math.floor(bird.getZ() + dz / length * ahead))) {
                return true;
            }
        }
        return false;
    }

    // ─── Tight spots ─────────────────────────────────────────────────────────

    /** Finishes a launch, or the way back out from under cover, before the manoeuvre asked for. */
    private boolean gettingClear(float deltaTime) {
        if (lifting) {
            if (bird.getY() < liftTo && !motion.blockedVertically()) {
                climb();
                return true;
            }
            lifting = false;
        }
        if (backOutFor > 0f) {
            backOutFor -= deltaTime;
            steering.steerTo(openSky, BACK_OUT_SPEED, deltaTime);
            return true;
        }
        return false;
    }

    /**
     * Frees a bird its flight has run into something: over it or round it ({@link AirSteering}), or,
     * under a crown or a ledge where climbing only presses it into the leaves, back to the last open
     * sky it came through.
     */
    private void settle(float deltaTime) {
        Vector3d position = bird.getPosition();
        boolean covered = AirProbe.isCovered(bird.getWorld(), position, bird.getHeight());
        if (!covered) {
            openSky.set(position);
            openSkySeen = true;
        }
        pinnedFor = blocked() ? pinnedFor + deltaTime : Math.max(0f, pinnedFor - deltaTime);
        if (covered && openSkySeen && pinnedFor >= PINNED_SECONDS) {
            pinnedFor = 0f;
            backOutFor = BACK_OUT_SECONDS;
            return;
        }
        steering.applyStuckRecovery(deltaTime);
    }
}
