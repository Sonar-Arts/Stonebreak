package com.stonebreak.mobs.vulture;

import com.stonebreak.items.weapon.CombatRolls;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.mobs.entities.ai.behavior.AiContext;
import com.stonebreak.mobs.entities.ai.behavior.Behavior;
import com.stonebreak.mobs.entities.ai.nav.AirProbe;
import com.stonebreak.mobs.entities.ai.nav.GroundProbe;
import java.util.List;
import com.stonebreak.world.TimeOfDay;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

/**
 * A vulture's whole day: roosting on its nest and guarding it, scouting, stalking, diving, carrying prey
 * home and recovering. At home outside the hunting hours it walks its rounds; a player who comes near is
 * warned off, and one who will not go is taken and thrown off the peak. One who hurts a chick it goes for
 * from wherever it is, and does not stop until it has dropped them far from the nest. {@link VultureMind}
 * decides which; this carries it out through {@link VultureWings} and tells the mind how it went.
 * One behaviour rather than several, because the phases hand over the same prey and the same flight.
 */
final class VultureHuntBehavior implements Behavior {

    private static final int PRIORITY = 0;

    /** How high its eyes are, in blocks above its feet. */
    private static final double EYE_HEIGHT = 1.2;
    /** Seconds between looks at the prey it stalks. */
    private static final float LOOK_INTERVAL = 0.25f;
    /** Prey may run this much farther than it would be noticed before the vulture lets it go. */
    private static final float GROUND_SLACK = 1.25f;
    /** The lowest it flies over the feet of small prey, to clear a step in the ground beside it. */
    private static final float MIN_GRAB_HEIGHT = 1f;
    private static final float MAX_PREY_SPEED = 8f;
    /** How much of a tick's movement counts toward the running prey's reckoned speed. */
    private static final float SPEED_SMOOTHING = 0.3f;

    /** From this near the nest it comes in over it, and settles once right above. */
    private static final float APPROACH_RANGE = 10f;
    private static final float OVER_NEST = 0.7f;
    private static final float APPROACH_HEIGHT = 4f;
    /** Standing this far off the perch, over the ground and in height, still counts as roosting. */
    private static final float PERCH_SLACK = 1.5f;
    private static final float PERCH_HEIGHT_SLACK = 8f;
    /** How far above the drop it crosses country, and how far below it must climb first. */
    private static final float DROP_APPROACH_HEIGHT = 3f;
    private static final float DROP_HEIGHT_SLACK = 1f;

    /** It turns this fast to face whoever it warns: a hop round within a few frames, so its wing beats (the
     * first second of the warning) come at the intruder face on. */
    private static final float WARN_TURN_SPEED = 720f;
    /** A warned intruder must get this much farther than {@link VultureTuning#WARN_RADIUS} to calm it. */
    private static final float WARN_SLACK = 2f;

    private static final float LEAVE_CLIMB = 40f;
    private static final float LEAVE_AIM = 200f;

    private final DireVulture vulture;
    private final VultureWings wings;
    private final VultureMind mind = new VultureMind();
    private final PreyFinder finder = new PreyFinder();
    private final GuardRounds rounds;
    private float shriekIn;

    /** The state the flight is set up for, behind {@link VultureMind#state()} by up to a tick; null to set it up afresh. */
    private VultureMind.State flying = VultureMind.State.ROOST;

    private final Vector3d perch = new Vector3d();
    /** Where the current circle or crossing goes. */
    private final Vector3d spot = new Vector3d();
    private double altitude;
    private float spotFor;
    private float lookIn;
    private EntityType lastKind;

    // The prey as last seen.
    private final Vector3d feet = new Vector3d();
    private final Vector3d lastFeet = new Vector3d();
    private boolean lastFeetKnown;
    private final Vector3f preyVelocity = new Vector3f();
    private boolean exposed;

    private final Vector3d aim = new Vector3d();
    private boolean committed;

    private double nearest;
    private float stalledFor;
    /** How far from the nest the intruder in its talons is taken. */
    private double evictRange;
    private float settingDownFor;
    private boolean settingDown;

    VultureHuntBehavior(DireVulture vulture, VultureWings wings) {
        this.vulture = vulture;
        this.wings = wings;
        this.rounds = new GuardRounds(vulture);
    }

    VultureMind mind() {
        return mind;
    }

    /**
     * A chick cried out under {@code culprit}'s blow: it goes for them, letting go of an animal it was
     * bringing home. A player in its talons it deals with first.
     */
    void avenge(Prey culprit) {
        if (vulture.heldEntity() != null) {
            vulture.openTalons();
            mind.breakOff();
        }
        if (mind.avenge(culprit)) {
            flying = null;
        }
    }

    @Override
    public int priority() {
        return PRIORITY;
    }

    @Override
    public boolean canStart(AiContext context) {
        return true;
    }

    @Override
    public void tick(AiContext context, float deltaTime) {
        VultureHome home = vulture.den();
        perch.set(home.perch());
        wings.setHaven(perch);
        mind.forget(culprit -> culprit.feet(feet) == null);
        mind.tick(deltaTime, isHuntingTime(context.world()), home.stands());
        if (mind.state() != flying) {
            enter(mind.state(), context);
        }
        switch (mind.state()) {
            case ROOST -> roost(context, deltaTime);
            case WARN -> warn(context, deltaTime);
            case SCOUT -> scout(context, home, deltaTime);
            case STALK -> stalk(deltaTime);
            case SWOOP -> swoop(deltaTime);
            case CARRY -> carry(context, home, deltaTime);
            case RECOVER -> wings.orbit(spot, VultureTuning.SCOUT_CIRCLE, altitude, VultureTuning.SCOUT_SPEED, deltaTime);
            case LEAVE -> leave(context, deltaTime);
        }
    }

    @Override
    public void stop(AiContext context) {
        wings.land();
    }

    /** Struck at home, it goes for whoever is about its nest; anywhere else it climbs away first, unless
     *  it is after someone who hurt a chick. */
    @Override
    public void onDamaged(AiContext context, float damage) {
        if (mind.state() == VultureMind.State.ROOST && !wings.airborne() && !mind.avenging()) {
            Prey near = nearestIntruder(context);
            if (near != null) {
                mind.defend(near);
                return;
            }
        }
        mind.hurt();
    }

    @Override
    public MobBehaviorState animationState() {
        if (!wings.airborne()) {
            if (mind.state() == VultureMind.State.WARN) {
                return MobBehaviorState.THREAT;
            }
            return rounds.walking() ? MobBehaviorState.WANDERING : MobBehaviorState.IDLE;
        }
        return switch (mind.state()) {
            case SWOOP -> MobBehaviorState.SWOOP;
            case CARRY -> MobBehaviorState.CARRY;
            default -> wings.gait();
        };
    }

    @Override
    public String debugName() {
        return "Hunt:" + mind.state();
    }

    /** Whether it is time to hunt in {@code world}; always in a world without a clock. */
    static boolean isHuntingTime(World world) {
        long ticks = world != null ? world.worldTicks() : -1L;
        return ticks < 0 || VultureTuning.isHuntingHour((int) Math.floorMod(ticks, (long) TimeOfDay.TICKS_PER_DAY));
    }

    private void enter(VultureMind.State state, AiContext context) {
        flying = state;
        if (state != VultureMind.State.ROOST && state != VultureMind.State.WARN) {
            wings.takeOff();
        }
        switch (state) {
            case ROOST -> rounds.halt(context);
            case WARN -> {
                rounds.halt(context);
                shriekIn = 0f; // at once
            }
            case SWOOP -> committed = false;
            case SCOUT -> {
                spotFor = 0f;
                lookIn = VultureTuning.SCAN_INTERVAL;
            }
            case STALK -> {
                lookIn = 0f;
                lastFeetKnown = false;
                preyVelocity.zero();
                exposed = true;
                if (mind.prey().feet(feet) != null) {
                    spot.set(feet);
                }
                wings.joinCircle(spot);
            }
            case CARRY -> {
                wings.liftOff();
                nearest = Double.MAX_VALUE;
                stalledFor = 0f;
                settingDown = false;
                settingDownFor = 0f;
                if (mind.guarding()) {
                    Vector3d position = vulture.getPosition();
                    evictRange = mind.avenging()
                            ? Math.max(VultureTuning.AVENGE_RANGE, distanceOver(perch) + VultureTuning.AVENGE_MIN_HAUL)
                            : VultureTuning.EVICT_RANGE;
                    EvictionCourse.outward(context.world(), perch, position, evictRange, spot);
                    altitude = Math.max(position.y, perch.y + VultureTuning.EVICT_CLIMB);
                }
            }
            case RECOVER -> {
                Vector3d position = vulture.getPosition();
                wings.circleFromHere(VultureTuning.SCOUT_CIRCLE, spot);
                // Up, but no higher than where it scouts from.
                altitude = Math.min(position.y + VultureTuning.RECOVER_HEIGHT,
                        Math.max(position.y, perch.y + VultureTuning.SCOUT_HEIGHT));
                wings.liftOff();
            }
            case LEAVE -> {
                vulture.openTalons();
                Vector3d position = vulture.getPosition();
                Vector3d player = context.nearestPlayer();
                Vector3d away = player != null ? new Vector3d(position).sub(player)
                        : new Vector3d(vulture.getForwardDirection());
                away.y = 0;
                if (away.lengthSquared() < 1e-4) {
                    away.set(1, 0, 0);
                }
                spot.set(away.normalize(LEAVE_AIM)).add(position);
                altitude = position.y + LEAVE_CLIMB;
            }
        }
    }

    // ─── On the nest ─────────────────────────────────────────────────────────

    private void roost(AiContext context, float deltaTime) {
        float off = distanceOver(perch);
        boolean home = !wings.airborne() && off <= PERCH_SLACK
                && Math.abs(vulture.getY() - perch.y) <= PERCH_HEIGHT_SLACK;
        if (watchForIntruders(context, home, deltaTime)) {
            return;
        }
        if (!wings.airborne()) {
            if (home) {
                rounds.walk(context, perch, deltaTime);
                return;
            }
            context.steering().stopMoving();
            wings.takeOff();
        }
        if (off > APPROACH_RANGE) {
            wings.cruise(perch, perch.y + APPROACH_HEIGHT * 2, VultureTuning.SCOUT_SPEED, deltaTime);
        } else if (off > OVER_NEST) {
            wings.glideTo(aim.set(perch).add(0, APPROACH_HEIGHT, 0), VultureTuning.SCOUT_SPEED, deltaTime);
        } else if (wings.touched() && vulture.getVelocity().y <= 0f) {
            wings.land();
        } else {
            // Aims below the nest, and below itself, so that it comes down on it rather than hang a hair
            // above: a bird without a nest has the spot it was set loose in, maybe off the ground.
            double below = Math.min(perch.y, vulture.getY()) - 1.0;
            wings.glideTo(aim.set(perch.x, below, perch.z), VultureTuning.SCOUT_SPEED, deltaTime);
        }
    }

    // ─── Guarding it ─────────────────────────────────────────────────────────

    /**
     * Whether someone at the nest took its attention: one it went for before, still about, it goes for
     * again at once, and one who hurt a chick wherever they are; anyone else it warns once it stands on
     * the nest.
     */
    private boolean watchForIntruders(AiContext context, boolean home, float deltaTime) {
        lookIn -= deltaTime;
        if (lookIn > 0f) {
            return false;
        }
        lookIn = LOOK_INTERVAL;
        Prey provoked = mind.intruder();
        if (provoked != null) {
            if (!mind.avenging() && !isNearNest(provoked, VultureTuning.CALM_RADIUS)) {
                mind.calm(); // gone
            } else if (provoked.seizable()) {
                mind.defend(provoked);
                return true;
            }
            return false;
        }
        Prey near = home ? nearestIntruder(context) : null;
        if (near != null) {
            mind.warn(near);
            return true;
        }
        return false;
    }

    /** It stands on its nest, drawn up and shrieking, until the intruder backs off or comes on. */
    private void warn(AiContext context, float deltaTime) {
        context.steering().stopMoving();
        Prey intruder = mind.prey();
        if (!isNearNest(intruder, VultureTuning.WARN_RADIUS + WARN_SLACK)) {
            mind.calm();
            return;
        }
        context.facePoint(feet, WARN_TURN_SPEED);
        if (Math.hypot(feet.x - perch.x, feet.z - perch.z) <= VultureTuning.ATTACK_RADIUS && intruder.seizable()) {
            mind.defend(intruder);
            return;
        }
        shriekIn -= deltaTime;
        if (shriekIn <= 0f) {
            shriekIn = VultureTuning.WARN_SHRIEK_SECONDS;
            vulture.emit(DireVulture.EVENT_SCREECH);
        }
    }

    /** The nearest player it would warn off its nest, or null. */
    private Prey nearestIntruder(AiContext context) {
        if (context.players() == null) {
            return null;
        }
        List<Prey> players = PreyFinder.players(context.players(), perch, VultureTuning.WARN_RADIUS);
        Prey nearest = null;
        double best = Double.MAX_VALUE;
        for (Prey player : players) {
            if (player.seizable() && isNearNest(player, VultureTuning.WARN_RADIUS)) {
                double distance = feet.distanceSquared(perch);
                if (distance < best) {
                    best = distance;
                    nearest = player;
                }
            }
        }
        return nearest;
    }

    /** Whether {@code who} stands within {@code radius} of the nest, over the ground and in height; sets {@link #feet}. */
    private boolean isNearNest(Prey who, float radius) {
        return who != null && who.feet(feet) != null
                && Math.hypot(feet.x - perch.x, feet.z - perch.z) <= radius
                && Math.abs(feet.y - perch.y) <= radius;
    }

    // ─── Looking for prey ────────────────────────────────────────────────────

    private void scout(AiContext context, VultureHome home, float deltaTime) {
        spotFor -= deltaTime;
        if (spotFor <= 0f || wings.skyEndsToward(spot)) { // nor does it wait at the edge of the known world
            spotFor = VultureTuning.SCOUT_SPOT_SECONDS;
            double angle = context.random().nextFloat() * Math.PI * 2.0;
            double out = VultureTuning.SCOUT_SPOT_RADIUS * Math.sqrt(context.random().nextFloat());
            spot.set(perch.x + Math.cos(angle) * out, perch.y, perch.z + Math.sin(angle) * out);
            wings.joinCircle(spot);
        }
        wings.orbit(spot, VultureTuning.SCOUT_CIRCLE, perch.y + VultureTuning.SCOUT_HEIGHT,
                VultureTuning.SCOUT_SPEED, deltaTime);

        lookIn -= deltaTime;
        if (lookIn <= 0f) {
            lookIn = VultureTuning.SCAN_INTERVAL;
            float radius = (float) Math.hypot(VultureTuning.HUNT_RADIUS, VultureTuning.HUNT_DEPTH);
            Prey found = PreyFinder.choose(finder.around(context.world(), context.players(), perch, radius),
                    vulture.getPosition(), lastKind, context.random(), prey -> isFairPrey(prey, home));
            if (found != null) {
                lastKind = found.kind();
                mind.hunt(found);
            }
        }
    }

    /** Free to take, on its hunting ground, not in the nest already, and out in the open. */
    private boolean isFairPrey(Prey prey, VultureHome home) {
        return !mind.ignores(prey) && prey.seizable() && prey.feet(feet) != null
                && isOnHuntingGround(feet, 1f) && !home.contains(feet) && isExposed(prey);
    }

    private boolean isOnHuntingGround(Vector3dc point, float slack) {
        return Math.hypot(point.x() - perch.x, point.z() - perch.z) <= VultureTuning.HUNT_RADIUS * slack
                && Math.abs(point.y() - perch.y) <= VultureTuning.HUNT_DEPTH * slack;
    }

    /** Whether the prey, whose {@link #feet} are current, is under open sky and in plain sight. */
    private boolean isExposed(Prey prey) {
        return !isRoofed(prey) && prey.visibleFrom(vulture.getPosition().add(0, EYE_HEIGHT, 0));
    }

    private boolean isRoofed(Prey prey) {
        return AirProbe.isCovered(vulture.getWorld(), feet, prey.height());
    }

    // ─── After it ────────────────────────────────────────────────────────────

    private void stalk(float deltaTime) {
        Prey prey = mind.prey();
        if (!follow(prey, deltaTime)) {
            mind.lostPrey();
            return;
        }
        lookIn -= deltaTime;
        if (lookIn <= 0f) {
            lookIn = LOOK_INTERVAL;
            exposed = isExposed(prey);
        }
        boolean guarding = mind.guarding();
        boolean avenging = mind.avenging();
        if (exposed) {
            spot.set(feet);
        } else if (avenging) {
            spot.set(feet.x, spot.y, feet.z); // in hiding: it stays overhead until they come out
        }
        if (!avenging && (guarding ? !isNearNest(prey, VultureTuning.CALM_RADIUS)
                : !isOnHuntingGround(feet, GROUND_SLACK))) {
            mind.giveUp();
            return;
        }
        mind.watch(deltaTime, exposed);
        if (mind.state() != VultureMind.State.STALK) {
            return;
        }
        float above = guarding ? VultureTuning.DEFEND_HEIGHT : VultureTuning.STALK_HEIGHT;
        // From far off it comes down to them on a slant: straight down first, it would lose sight of them.
        double slant = Math.max(0f, distanceOver(spot) - VultureTuning.DIVE_RANGE) * VultureTuning.STALK_SLANT;
        double height = Math.clamp(vulture.getY(), spot.y + above, spot.y + above + slant);
        wings.orbit(spot, VultureTuning.STALK_CIRCLE, height, VultureTuning.STALK_SPEED, deltaTime);
        if (exposed && mind.seconds() >= VultureTuning.STALK_MIN_SECONDS
                && distanceOver(feet) <= VultureTuning.DIVE_RANGE
                && vulture.getY() - grabHeight(prey) >= VultureTuning.DIVE_MIN_HEIGHT
                && isExposed(prey)) {
            mind.dive();
            vulture.emit(DireVulture.EVENT_SCREECH);
        }
    }

    private void swoop(float deltaTime) {
        Prey prey = mind.prey();
        if (!follow(prey, deltaTime) || isRoofed(prey)) {
            mind.breakOff();
            return;
        }
        Vector3d position = vulture.getPosition();
        double height = grabHeight(prey);
        if (distanceOver(feet) <= VultureTuning.GRAB_REACH
                && Math.abs(position.y - height) <= VultureTuning.GRAB_REACH) {
            grab(prey, aim.set(feet.x, height, feet.z));
            return;
        }
        if (!committed) {
            float lead = Math.min((float) position.distance(feet) / VultureTuning.DIVE_SPEED,
                    VultureTuning.LEAD_MAX_SECONDS);
            aim.set(feet.x + preyVelocity.x * lead, height, feet.z + preyVelocity.z * lead);
            committed = position.distance(aim) <= VultureTuning.DIVE_COMMIT;
        }
        boolean missed = committed && position.distance(aim) < 0.3;
        // Contacts of the flight before the dive do not count against it.
        boolean blocked = wings.blocked() && mind.seconds() > 2 * deltaTime;
        if (missed || blocked || mind.seconds() >= VultureTuning.DIVE_MAX_SECONDS) {
            mind.breakOff();
            return;
        }
        wings.dive(aim, deltaTime);
    }

    /** The talons reach {@code prey}, held from {@code grip}: it saves and gets a graze, or it is taken. */
    private void grab(Prey prey, Vector3dc grip) {
        wings.hover();
        if (!wings.fits(grip)) {
            mind.breakOff(); // up against a wall: no room for the wings
            return;
        }
        Vector3d from = vulture.getPosition();
        if (prey.saves(VultureTuning.GRAB_SAVE_DC)) {
            prey.strike(CombatRolls.attack(vulture.random(), VultureTuning.GRAZE).amount(), from);
            mind.breakOff();
            return;
        }
        prey.strike(CombatRolls.attack(vulture.random(), VultureTuning.GRIP).amount(), from);
        if (!prey.seizable() || !prey.seize(vulture)) {
            mind.breakOff(); // the blow killed it, or something else got it first
            return;
        }
        vulture.setPosition(grip);
        vulture.emit(DireVulture.EVENT_GRAB);
        mind.grabbed();
    }

    /** Notes where the prey is and how fast it goes; false once it is dead, gone or taken. */
    private boolean follow(Prey prey, float deltaTime) {
        if (!prey.seizable() || prey.feet(feet) == null) {
            return false;
        }
        if (lastFeetKnown && deltaTime > 0f) {
            Vector3f moved = new Vector3f((float) (feet.x - lastFeet.x), 0f, (float) (feet.z - lastFeet.z))
                    .div(deltaTime);
            preyVelocity.lerp(moved, SPEED_SMOOTHING);
            if (preyVelocity.length() > MAX_PREY_SPEED) {
                preyVelocity.normalize(MAX_PREY_SPEED);
            }
        }
        lastFeet.set(feet);
        lastFeetKnown = true;
        return true;
    }

    /** The height of its feet when its talons close round the top of {@code prey}. */
    private double grabHeight(Prey prey) {
        return feet.y + Math.max(prey.height() - VultureTuning.GRIP_Y, MIN_GRAB_HEIGHT);
    }

    // ─── Bringing it home ────────────────────────────────────────────────────

    private void carry(AiContext context, VultureHome home, float deltaTime) {
        if (!stillHolds(context)) {
            vulture.openTalons();
            mind.breakOff();
            return;
        }
        if (mind.guarding()) {
            evict(deltaTime);
            return;
        }
        // The prey's feet, not the bird's, end up DROP_HEIGHT above the nest.
        Vector3d drop = aim.set(perch).add(0, VultureTuning.DROP_HEIGHT + vulture.load(), 0);
        Vector3d position = vulture.getPosition();
        settingDown |= !home.stands() || stalled(position.distance(drop), deltaTime);
        if (settingDown) {
            setDown(position, deltaTime);
            return;
        }

        float off = distanceOver(drop);
        boolean below = position.y < drop.y - DROP_HEIGHT_SLACK;
        if (off <= OVER_NEST && !below && position.y <= drop.y + DROP_HEIGHT_SLACK) {
            letGo();
        } else if (off > APPROACH_RANGE || (below && wings.touched())) {
            wings.cruise(drop, drop.y + DROP_APPROACH_HEIGHT, VultureTuning.CARRY_SPEED, deltaTime);
        } else if (below) {
            wings.climb(); // at the foot of its own peak: up first, then in
        } else {
            wings.glideTo(drop, VultureTuning.CARRY_SPEED, deltaTime);
        }
    }

    /** Whether it has got no nearer for {@link VultureTuning#CARRY_STALLED_SECONDS}, being {@code left} away now. */
    private boolean stalled(double left, float deltaTime) {
        if (left < nearest - 1.0) {
            nearest = left;
            stalledFor = 0f;
        } else {
            stalledFor += deltaTime;
        }
        return stalledFor >= VultureTuning.CARRY_STALLED_SECONDS;
    }

    /**
     * An intruder in its talons: out from the nest over the lowest ground, and let go once the fall
     * would kill, or at the end of the way out, or where it can get no farther. Never over water if it
     * can help it. Whoever hurt a chick it always takes the whole way.
     */
    private void evict(float deltaTime) {
        Vector3d position = vulture.getPosition();
        double out = Math.hypot(position.x - perch.x, position.z - perch.z);
        double preyFeet = position.y - vulture.load();
        World world = vulture.getWorld();
        double ground = EvictionCourse.groundBelow(world, position.x, preyFeet, position.z);
        boolean deadly = preyFeet - ground >= VultureTuning.KILLING_FALL
                && !EvictionCourse.isWater(world, position.x, ground, position.z);
        boolean farEnough = out >= VultureTuning.EVICT_MIN_RANGE && deadly && !mind.avenging();
        if (farEnough || out >= evictRange - 1.0
                || stalled(position.distance(spot.x, altitude, spot.z), deltaTime)) {
            letGo();
            return;
        }
        wings.cruise(spot, altitude, VultureTuning.CARRY_SPEED, deltaTime);
    }

    private boolean stillHolds(AiContext context) {
        return vulture.heldPlayer() >= 0 ? context.players().holdsPlayer(vulture.heldPlayer(), vulture)
                : vulture.heldEntity() != null;
    }

    /** It cannot get home: down to the ground right here, and lets go close above it. */
    private void setDown(Vector3dc position, float deltaTime) {
        settingDownFor += deltaTime;
        double preyFeet = position.y() - vulture.load();
        double ground = GroundProbe.groundLevel(vulture.getWorld(), position.x(), position.z(), preyFeet);
        boolean overWater = GroundProbe.waterSurface(vulture.getWorld(), position.x(), preyFeet, position.z())
                != Double.NEGATIVE_INFINITY;
        boolean landed = wings.touched() && settingDownFor > 2 * deltaTime; // sinking by then: not a ceiling
        if (preyFeet - ground <= VultureTuning.SET_DOWN_HEIGHT || overWater || landed
                || settingDownFor >= VultureTuning.SET_DOWN_MAX_SECONDS) {
            letGo();
        } else {
            wings.sink();
        }
    }

    private void letGo() {
        vulture.openTalons();
        mind.delivered();
    }

    // ─── Leaving ─────────────────────────────────────────────────────────────

    private void leave(AiContext context, float deltaTime) {
        if (mind.seconds() >= VultureTuning.LEAVE_MAX_SECONDS || wings.skyEndsToward(spot)
                || context.distanceToNearestPlayer() > VultureTuning.LEAVE_DISTANCE) {
            World world = context.world();
            EntityManager entities = world != null ? world.getEntityManager() : null;
            if (entities != null) {
                entities.removeEntity(vulture);
            }
            return;
        }
        wings.cruise(spot, altitude, VultureTuning.STALK_SPEED, deltaTime);
    }

    private float distanceOver(Vector3dc point) {
        return (float) Math.hypot(point.x() - vulture.getX(), point.z() - vulture.getZ());
    }
}
