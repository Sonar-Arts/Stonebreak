package com.stonebreak.mobs.entities.ai.behavior;

import com.stonebreak.abi.MindsAbi;
import com.stonebreak.abi.MindsAbi.sbg_mind_state;
import com.stonebreak.abi.MindsAbi.sbg_seen;
import com.stonebreak.abi.Scratch;
import com.stonebreak.mobs.entities.EntityHost;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.ai.Mind;
import com.stonebreak.mobs.entities.ai.nav.PathAgent;
import com.stonebreak.mobs.entities.ai.nav.Steering;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Random;

/**
 * Everything a behaviour is allowed to reach: its mob, its navigation, a source of randomness, and where the players are. What of it is a rule is
 * libstonebreak's ({@code stonebreak/minds.h}, "what a behaviour can do"); this is the door to it.
 *
 * <p>Passing this rather than letting behaviours reach for {@code Game} statics is what makes them testable: a test builds a context over a stub mob
 * with a seeded {@link Random} and {@link PlayerLocator#NONE}.
 *
 * <p>The context is per-mob and lives as long as the mob does; {@link #deltaTime()} is refreshed each tick so a behaviour's {@code canStart} can
 * express a per-second probability.
 */
public final class AiContext {

    private final LivingEntity entity;
    private final PathAgent nav;
    private final Random random;
    private final PlayerLocator players;
    /** That of {@link #nav}, or one of its own; null without a mob. */
    private final Mind mind;

    private final Vector3d playerScratch = new Vector3d();
    private final Vector3d selfScratch = new Vector3d();
    private final Vector3d attacker = new Vector3d();

    public AiContext(LivingEntity entity, PathAgent nav, Random random, PlayerLocator players) {
        this.entity = entity;
        this.nav = nav;
        this.random = random;
        this.players = players;
        mind = nav != null ? nav.mind() : entity != null ? new Mind(entity) : null;
        if (mind != null) mind.watch(players);
    }

    public LivingEntity entity() {
        return entity;
    }

    public PathAgent nav() {
        return nav;
    }

    public Steering steering() {
        return nav.steering();
    }

    public World world() {
        return entity.getWorld();
    }

    public Random random() {
        return random;
    }

    /** Seconds elapsed in the tick currently being processed. */
    public float deltaTime() {
        return mind == null ? 0f : sbg_mind_state.get_seconds(mind.state());
    }

    void setDeltaTime(float deltaTime) {
        if (mind != null) sbg_mind_state.set_seconds(mind.state(), deltaTime);
    }

    /** A uniform float in {@code [min, max)}. */
    public float randomBetween(float min, float max) {
        return min + random.nextFloat() * (max - min);
    }

    /**
     * The nearest player's position, or {@code null}. The returned vector is scratch owned by this
     * context — read it, do not retain it.
     */
    public Vector3d nearestPlayer() {
        try (Scratch s = Scratch.open()) {
            MemorySegment row = s.bytes(sbg_seen.BYTES);
            return EntityHost.check(MindsAbi.sbg_mind_nearest(mind.handle(), row)) == 0 ? null : PlayerRoster.position(row, playerScratch);
        }
    }

    /** Distance to the nearest player, or {@link Float#MAX_VALUE} when there is none. */
    public float distanceToNearestPlayer() {
        return distanceTo(nearestPlayer());
    }

    /**
     * The player this mob is after — the one it has locked onto ({@link LivingEntity#lockedTargetPlayerId}),
     * else the one its stealth awareness tracks (#321), else the nearest — or {@code null}. Scratch
     * owned by this context: read it, do not retain it.
     */
    public Vector3d targetPlayer() {
        try (Scratch s = Scratch.open()) {
            MemorySegment at = s.bytes(24);
            return EntityHost.check(MindsAbi.sbg_mind_target(set(), at)) == 0 ? null : point(at, playerScratch);
        }
    }

    /** The mind, which knows by now whom its mob is set on. */
    private MemorySegment set() {
        sbg_mind_state.set_prefers(mind.state(), entity.lockedTargetPlayerId());
        return mind.handle();
    }

    private static Vector3d point(MemorySegment from, Vector3d out) {
        return out.set(from.getAtIndex(ValueLayout.JAVA_DOUBLE, 0), from.getAtIndex(ValueLayout.JAVA_DOUBLE, 1), from.getAtIndex(ValueLayout.JAVA_DOUBLE, 2));
    }

    /**
     * Turns the mob toward {@link #targetPlayer()} without moving it.
     *
     * @return degrees still left to turn, or {@link Float#MAX_VALUE} when there is no player
     */
    public float faceTarget(float turnSpeedDegPerSec) {
        return facePoint(targetPlayer(), turnSpeedDegPerSec);
    }

    /**
     * Turns the mob toward {@code point} without moving it; a turn speed of zero only measures.
     *
     * @return degrees still left to turn, or {@link Float#MAX_VALUE} when {@code point} is null
     */
    public float facePoint(Vector3dc point, float turnSpeedDegPerSec) {
        try (Scratch s = Scratch.open()) {
            return (float) EntityHost.check((double) MindsAbi.sbg_mind_face(mind.handle(), point == null ? MemorySegment.NULL : s.point(point), turnSpeedDegPerSec));
        }
    }

    /** Distance from this mob to {@code point}, or {@link Float#MAX_VALUE} when it is null. */
    public float distanceTo(Vector3dc point) {
        return point == null ? Float.MAX_VALUE : (float) selfScratch.set(entity.getX(), entity.getY(), entity.getZ()).distance(point);
    }

    /** Whether {@link #targetPlayer()} is in clear sight from {@code eye}. */
    public boolean canSeeTarget(Vector3dc eye) {
        return sees(eye, false);
    }

    /** {@link #canSeeTarget}, with leaves no bar to the view. */
    public boolean canSeeTargetThroughLeaves(Vector3dc eye) {
        return sees(eye, true);
    }

    private boolean sees(Vector3dc eye, boolean throughLeaves) {
        try (Scratch s = Scratch.open()) {
            return EntityHost.check(MindsAbi.sbg_mind_sees_target(set(), s.point(eye), throughLeaves ? 1 : 0)) != 0;
        }
    }

    /** Lands a blow from this mob on {@link #targetPlayer()}; see {@link PlayerLocator#hurtPlayer}. */
    public boolean hurtTarget(float amount, float knockback) {
        return EntityHost.check(MindsAbi.sbg_mind_hurt_target(set(), amount, knockback)) != 0;
    }

    /** The players this mob can perceive. */
    public PlayerLocator players() {
        return players;
    }

    /**
     * Whether this mob knows the player is there to fight: always for a mob without stealth
     * awareness, only while ALERTED for one with it — an unaware goblin does not swing at a
     * stealthed player who wanders into reach (#321).
     */
    public boolean alertedToPlayer() {
        return EntityHost.check(MindsAbi.sbg_mind_alerted(mind.handle())) != 0;
    }

    /** Whether the nearest player is sprinting — skittish mobs notice that from further off. */
    public boolean nearestPlayerSprinting() {
        try (Scratch s = Scratch.open()) {
            MemorySegment row = s.bytes(sbg_seen.BYTES);
            return EntityHost.check(MindsAbi.sbg_mind_nearest(mind.handle(), row)) != 0 && (sbg_seen.get_flags(row) & MindsAbi.SBG_SEEN_SPRINTING) != 0;
        }
    }

    /**
     * Where the hit being reported came from, or {@code null} when its source did not say (a
     * status effect ticking, an unattributed projectile). Meaningful inside
     * {@link Behavior#onDamaged}; the returned vector is owned by this context.
     */
    public Vector3d attacker() {
        MemorySegment state = mind.state();
        return sbg_mind_state.get_attacker_known(state) == 0 ? null : attacker.set(sbg_mind_state.get_attacker(state, 0),
            sbg_mind_state.get_attacker(state, 1), sbg_mind_state.get_attacker(state, 2));
    }

    /** Who did the harm that the behaviours hear of next; null: nobody knows. */
    public void setAttacker(Vector3dc attackerPosition) {
        try (Scratch s = Scratch.open()) {
            EntityHost.check(MindsAbi.sbg_mind_blame(mind.handle(), attackerPosition == null ? MemorySegment.NULL : s.point(attackerPosition)));
        }
    }

    /** See {@link CloseIn}. */
    boolean closeIn(Vector3dc point, float distance, float speed, boolean holding) {
        try (Scratch s = Scratch.open()) {
            return EntityHost.check(MindsAbi.sbg_mind_close_in(mind.handle(), point == null ? MemorySegment.NULL : s.point(point), distance, speed,
                holding ? 1 : 0)) != 0;
        }
    }

    /** See {@link ThreatSense.ByType}. */
    Vector3d threat(int types, float scanRadius, float range, Vector3d out) {
        try (Scratch s = Scratch.open()) {
            MemorySegment at = s.bytes(24);
            return EntityHost.check(MindsAbi.sbg_mind_threat(mind.handle(), types, scanRadius, range, at)) == 0 ? null : point(at, out);
        }
    }
}
