package com.stonebreak.frozen.living;

import com.stonebreak.util.SimClock;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import com.stonebreak.world.World;
import com.stonebreak.items.weapon.DamageRoll;
import com.stonebreak.items.weapon.DamageType;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.mobs.entities.HitKind;
import com.stonebreak.mobs.entities.LivingEntity.DamageSource;

/** {@code LivingEntity} as it was in Java (#481), without its AI, its sounds, how it is drawn and hit by rays. Never edit. */
public abstract class FrozenLivingEntity extends FrozenEntity {
    /** Weapon id of a hit that was not a melee swing (arrows, spells, abilities, damage over time). */
    public static final int NO_WEAPON = -1;

    // Components
    private final FrozenLivingEntityCombat combat = new FrozenLivingEntityCombat(this);
    private final FrozenLivingEntityStatusEffects statusEffects = new FrozenLivingEntityStatusEffects(this);
    private final FrozenLivingEntityLocomotion locomotion = new FrozenLivingEntityLocomotion(this);

    // Movement and behavior
    protected float moveSpeed;
    protected boolean isMoving;

    // Physical properties
    protected float legHeight; // Distance from ground to bottom of body

    /**
     * Upward velocity applied by {@link #jump()}. Under entity gravity (40),
     * the jump apex is {@code v²/80} blocks: 8.5 peaks at only ~0.90 — never
     * clearing a full block — so the default is 10.5 (apex ~1.38), enough for
     * every mob to mount a one-block ledge even from a standstill flush
     * against it. Subclasses override for stronger hops (chicken: 12).
     */
    protected float jumpVelocity = 10.5f;

    /**
     * Clip clock for SBE-driven rendering (the engine's native clip clock while this entity is in an
     * {@link FrozenEntityManager}); the continuous half is ticked every update, the state half by the AI.
     */
    protected final FrozenEntityClipClock clipClock = new FrozenEntityClipClock();

    /**
     * Creates a new living entity at the specified position.
     */
    public FrozenLivingEntity(World world, Vector3dc position, FrozenEntityType type) {
        super(world, position);

        // Set properties based on entity type
        this.maxHealth = type.getMaxHealth();
        this.health = maxHealth;
        this.moveSpeed = type.getMoveSpeed();
        this.width = type.getWidth();
        this.height = type.getHeight();
        this.length = type.getLength();
        this.legHeight = type.getLegHeight();

        this.isMoving = false;
    }

    /**
     * Updates the living entity's state, including invulnerability and movement.
     */
    @Override
    public void update(float deltaTime) {
        // Update invulnerability timer
        combat.updateInvulnerability(deltaTime);

        // Water forces (buoyancy, drag, current) belong to the physics step, where they act on the
        // velocity about to be integrated — see FrozenEntityWaterPhysics.

        // Update movement state
        isMoving = locomotion.computeIsMoving();

        // Rooted entities are pinned in place — kill residual horizontal drift
        // (knockback slide, water flow) before it integrates into position.
        locomotion.pinIfRooted();

        // Apply basic physics
        applyPhysics(deltaTime);

        // Tick timed debuffs (burning DOT, stun, armor break, ...)
        updateStatusEffects(deltaTime);

        // Tick the Illusionist Bewildered/panic timer; clear the forced target when it lapses.
        combat.updateBewildered(deltaTime);

        // Update AI behavior — suppressed while stunned or seated in a vehicle
        if (!isStunned() && !isRiding()) {
            updateAI(deltaTime);
        }

        // Advance the clip clock; SBE renderers sample animations from it.
        clipClock.advance(deltaTime, 0.0f);

    }

    /**
     * Runs this entity's AI for one tick. The default drives the shared mob
     * framework: stealth awareness perceives first, so the {@link MobAI}'s
     * awareness-driven behaviours (investigate, pursue, search) act on this
     * tick's state. Subclasses with
     * bespoke behaviour may override.
     */
    protected void updateAI(float deltaTime) {
    }

    /**
     * Makes the entity jump by applying {@link #jumpVelocity} upward. Only
     * fires on the ground; immediately clears onGround to prevent double jumps
     * (same scheme as the player).
     */
    public void jump() {
        locomotion.jump();
    }

    /**
     * A swim stroke: pushes the mob up through the water it is in.
     *
     * <p>Distinct from {@link #jump()}, which needs ground to push off and so does nothing to a mob
     * floating in a lake. This is what gets a mob over the lip of a bank and back onto land.
     *
     * <p>It uses the mob's <em>own jump strength</em>, and that is the whole reason it works. A mob
     * floating at the surface is barely submerged, so it is fighting nearly full gravity: a gentle
     * paddle lifts it a few centimetres and it stays pinned against the bank forever. A stroke as
     * strong as its jump clears the same one-block ledge in water that it clears on land.
     */
    public void swimUp() {
        locomotion.swimUp();
    }

    /** How high a swim stroke carries this mob, in blocks — what a shore must be within. */
    public float getSwimStrokeReach() {
        return locomotion.swimStrokeReach();
    }

    /**
     * How high this mob's jump actually carries it, in blocks. Route planning derives its climb
     * limit from this rather than from a constant, so a stronger jumper plans routes a weaker one
     * will not — and the two can never disagree, because both read the same velocity.
     */
    public float getJumpApexHeight() {
        return locomotion.jumpApexHeight();
    }

    /**
     * Whether this mob is <em>at home</em> in water — not whether it can swim at all.
     *
     * <p>Every mob can swim: water holds them up and they can stroke their way to a bank, which is
     * what stops a cow that fell in a lake from being stranded there. This flag is about
     * preference: waterfowl route through water as readily as over grass and will happily settle
     * on it, while everything else pays a steep cost to cross and never chooses to rest there.
     */
    public boolean canSwim() {
        return false;
    }

    /**
     * Whether this mob <em>lives</em> in water: it is put down in it rather than beside it, and stays
     * there — it never climbs into a boat.
     */
    public boolean isAquatic() {
        return false;
    }

    /**
     * Handles damage to the living entity with invulnerability frames.
     */
    @Override
    public void damage(float amount) {
        damage(amount, DamageSource.UNKNOWN);
    }

    /** @return whether the hit counted (see {@link FrozenLivingEntityCombat#damage}) */
    public boolean damage(float amount, DamageSource source) {
        return damage(amount, source, null, true);
    }

    /**
     * Authoritative damage application; see {@link FrozenLivingEntityCombat#damage}.
     *
     * @param attackerPos       authoritative attacker position for knockback direction, or
     *                          null when unknown (then no knockback)
     * @param creditLocalPlayer whether PLAYER-source stats/XP credit the local player; the
     *                          server passes false for remote attackers so the host isn't
     *                          credited for their kills
     */
    public boolean damage(float amount, DamageSource source, Vector3dc attackerPos, boolean creditLocalPlayer) {
        return damage(amount, source, source.defaultDamageType(), attackerPos, creditLocalPlayer);
    }

    /** As {@link #damage(float, DamageSource, Vector3dc, boolean)}, with an explicit damage type. */
    public boolean damage(float amount, DamageSource source, DamageType type,
                          Vector3dc attackerPos, boolean creditLocalPlayer) {
        return damage(amount, source, type, NO_WEAPON, attackerPos, creditLocalPlayer);
    }

    /**
     * As {@link #damage(float, DamageSource, DamageType, Vector3dc, boolean)}, from the melee weapon
     * {@code weaponId}. A hit with a weapon is a {@link HitKind#MELEE} intent on a network shadow;
     * one without ({@link #NO_WEAPON}) an {@link HitKind#ABILITY} intent.
     */
    public boolean damage(float amount, DamageSource source, DamageType type, int weaponId,
                          Vector3dc attackerPos, boolean creditLocalPlayer) {
        return damage(DamageRoll.plain(amount), source, type, weaponId, attackerPos, creditLocalPlayer);
    }

    /** An attack's {@link DamageRoll} as an ability hit of the local player. */
    public boolean damage(DamageRoll roll, DamageSource source) {
        return damage(roll, source, source.defaultDamageType(), NO_WEAPON, null, true);
    }

    /** As {@link #damage(float, DamageSource, DamageType, int, Vector3dc, boolean)}, from a roll that may be a crit. */
    public boolean damage(DamageRoll roll, DamageSource source, DamageType type, int weaponId,
                          Vector3dc attackerPos, boolean creditLocalPlayer) {
        HitKind kind = weaponId != NO_WEAPON ? HitKind.MELEE : HitKind.ABILITY;
        return combat.damage(roll, source, type, weaponId, attackerPos, creditLocalPlayer, kind);
    }

    /**
     * The local player's hit of a given {@link HitKind} — on a network shadow the kind tells
     * the server which rules validate the intent (melee reach/cooldown/weapon vs an ability
     * profile). Off a shadow it behaves like {@link #damage(float, DamageSource)}.
     */
    public boolean damage(float amount, DamageSource source, HitKind kind) {
        return combat.damage(DamageRoll.plain(amount), source, source.defaultDamageType(), NO_WEAPON, null, true, kind);
    }

    /**
     * One damage-over-time tick (burn, bleed, rot). It has an invulnerability window of its own, so a
     * tick and a direct hit of the same source never swallow each other. Never credits the local
     * player: on the server this ticks the real mob, where that would resolve the HOST's Player.
     */
    void damageOverTime(float amount, DamageSource source) {
        combat.damage(DamageRoll.plain(amount), source, source.defaultDamageType(), DOT_TICK, null, false,
                HitKind.ABILITY);
    }

    /** The {@code weaponId} of a {@link #damageOverTime} tick: its own invulnerability key. */
    static final int DOT_TICK = -2;

    /**
     * The {@code weaponId} of an Electricity rune's jump: its own invulnerability key, so a jump landing just before
     * the spell itself reaches a creature does not swallow that stronger hit.
     */
    public static final int CHAIN_JUMP = -3;

    /** Applies already-multiplied damage to health via {@link FrozenEntity#damage} (may trigger death). */
    void applyBaseDamage(float effectiveAmount) {
        super.damage(effectiveAmount);
    }

    /** The status-effect component, for sibling components. */
    FrozenLivingEntityStatusEffects statusEffects() { return statusEffects; }

    // ─────────────────────────────────────────────── Status effects

    /**
     * Applies (or refreshes) a timed debuff. Same-type effects are refreshed rather than stacked.
     *
     * <p>On a network shadow this never mutates local state (like {@link #damage}): a shadow
     * never ticks, so the effect would neither expire nor reach the real mob. The application
     * is forwarded to the server as an intent instead (#339) and comes back replicated
     * ({@link #applyNetworkStatus}).
     */
    public void applyStatusEffect(StatusEffectType type, float duration, float magnitude) {
        applyStatusEffect(type, duration, magnitude, FrozenStatusEffect.NO_CREDIT);
    }

    /**
     * As {@link #applyStatusEffect(StatusEffectType, float, float)}, crediting a DOT's ticks to the player
     * {@code creditPlayerId} (server-side: the caster sees each tick's number and gets the kill).
     */
    public void applyStatusEffect(StatusEffectType type, float duration, float magnitude, int creditPlayerId) {
        if (isNetworkShadow()) {
            if (alive && statusEffects.shouldForward(type, duration, magnitude, SimClock.nanoTime())) {
                sent("effect " + type + duration + " " + magnitude);
            }
            return;
        }
        statusEffects.apply(type, duration, magnitude, creditPlayerId);
    }

    /** The active status effects as a {@link com.stonebreak.mobs.entities.status.StatusEffectBits} set. */
    public int getStatusEffectBits() {
        return statusEffects.activeBits();
    }

    /**
     * Client shadow: adopts the server's replicated health fraction and active status effects
     * (#371). Health is set directly — the shadow never dies from it; the despawn does that.
     */
    public void applyNetworkStatus(float healthFraction, int statusBits) {
        float fraction = healthFraction > 0f ? Math.min(1f, healthFraction) : 0f;
        setHealth(fraction * getMaxHealth());
        statusEffects.setReplicatedBits(statusBits);
    }

    // Package-private so tests can advance the DOT clock directly without a full update().
    void updateStatusEffects(float deltaTime) {
        statusEffects.update(deltaTime);
    }

    /** Removes any active status effect of the given type (no-op if absent). */
    public void removeStatusEffect(StatusEffectType type) {
        statusEffects.remove(type);
    }

    /** True while a status effect of the given type is active. */
    public boolean hasStatusEffect(StatusEffectType type) {
        return statusEffects.has(type);
    }

    /** Magnitude of the active effect of the given type, or {@code 0f} if none is active. */
    public float getStatusEffectMagnitude(StatusEffectType type) {
        return statusEffects.magnitude(type);
    }

    /** True while any STUNNED effect is active — suppresses AI updates. */
    public boolean isStunned() {
        return statusEffects.isStunned();
    }

    /** True while any ROOT (or STUNNED — stun implies immobility) effect is active. */
    public boolean isRooted() {
        return statusEffects.isRooted();
    }

    /**
     * Combined multiplier applied to incoming damage from {@code source}: Armor Break composed with Exposed
     * (multiplicative across the two debuff types, max-of-magnitude within each); magical sources are
     * additionally amplified by any active Amplified debuff. Pure — Spellmarked consumption
     * (a mutation) happens separately in {@link #damage}.
     */
    public float getIncomingDamageMultiplier(DamageSource source) {
        return statusEffects.incomingDamageMultiplier(source);
    }

    /** Multiplier applied to movement speed; {@code 1.0} with no Cripple active, lower otherwise. */
    public float getMoveSpeedMultiplier() {
        return statusEffects.moveSpeedMultiplier();
    }

    /** XP awarded to the player when this entity is killed. Override in subclasses. */
    public int getXpReward() { return 0; }

    /**
     * How far above its position the model floats, in blocks: 0 for anything that stands. Visual
     * only — collision and pathing still treat the mob as standing on the ground.
     */
    public float renderLift() { return 0f; }

    /**
     * How far past its collision box the model may reach in any pose, in blocks: room for heads, tails and swinging arms.
     * What culls the model by a sphere (shadow casters) adds it to the box; {@code ShadowCasterSphereTest} holds every
     * mob's clips to it.
     */
    public float limbReach() { return 1f; }

    /**
     * The tallest rise this entity walks straight up without jumping, in blocks: half a block for
     * anything with feet. Collision, route planning and the obstacle hop all read it, so a mob
     * that glides up whole blocks never stops to jump at one.
     */
    public float getMaxStepUp() { return com.stonebreak.mobs.entities.ai.nav.NavProfiles.MAX_STEP_UP; }

    /**
     * How fast this entity sinks with nothing under it, in blocks per second, or 0 to fall like a
     * stone. Collision caps the fall at this speed; pair it with {@link #getMaxGlideDrop()} so its
     * routes use the drops it can float down.
     */
    public float getGlideSinkSpeed() { return 0f; }

    /** The tallest drop a route may glide this entity down, in blocks, or 0 for a walker's usual. */
    public float getMaxGlideDrop() { return 0f; }

    // ─────────────────────────────────────────────── Illusionist Fracture stubs

    /** World position of the most recent attacker (null if unknown / the local player). */
    public Vector3d getLastAttackerPosition() { return combat.getLastAttackerPosition(); }

    /** Puts this entity into the Bewildered panic state for {@code duration} seconds. */
    public void setBewildered(float duration) { combat.setBewildered(duration); }

    /** Names an entity this one should attack next, overriding normal AI target selection. */
    public void setForcedAttackTarget(FrozenLivingEntity target) { combat.setForcedAttackTarget(target); }

    /** True while this entity is panicked (Fracture at full Doubt). */
    public boolean isBewildered() { return combat.isBewildered(); }

    /** The forced attack target set by Fracture, or null. */
    public FrozenLivingEntity getForcedAttackTarget() { return combat.getForcedAttackTarget(); }

    /**
     * Whether this mob counts {@code other} as one of its own — never fights it, never shoots it.
     * By default a mob's own kind; goblins draw the line by pack and camp instead.
     */
    public boolean isAllyOf(FrozenLivingEntity other) { return other != null && other.getType() == getType(); }

    /**
     * The world-space horizontal direction this entity's model front points,
     * derived from the current yaw and the type's model yaw offset. Used by sight cones and any forward probing.
     */
    public Vector3f getForwardDirection() {
        return locomotion.forwardDirection();
    }

    /**
     * Applies knockback away from the attacking player. Call from {@link #onDamage} when
     * source is {@link DamageSource#PLAYER}.
     */
    protected void applyPlayerKnockback() {
        combat.applyPlayerKnockback();
    }

    /**
     * Whether the local player's attacks and abilities may target this entity. Hits on a target
     * that can't take damage must not pay out Rage, lifesteal, Quarry or debuffs.
     */
    public boolean isPlayerAttackable() { return isAlive(); }

    /**
     * Applies an instantaneous knockback impulse in an arbitrary horizontal direction
     * (e.g. away from a charge line or an ability's impact point), plus a vertical lift.
     * {@code horizontalDirection} need not be normalized; only its horizontal (XZ) component is used.
     */
    public void applyKnockback(Vector3f horizontalDirection, float horizontalForce, float verticalForce) {
        if (isNetworkShadow()) {
            // A shadow never integrates velocity: send the push to the real entity (the server
            // takes it only right after our hit on it), like damage().
            sent("push " + horizontalDirection + horizontalForce + verticalForce);
            return;
        }
        locomotion.applyKnockback(horizontalDirection, horizontalForce, verticalForce);
    }

    // Abstract methods that must be implemented by subclasses

    /**
     * Called when the entity takes damage.
     */
    public abstract void onDamage(float damage, DamageSource source);

    /**
     * Server: a hit, projectile, spell or lingering effect of player {@code playerId} cost it health,
     * maybe its last. Comes after {@link #onDamage}, which does not know whose blow it was; never for
     * a player mobs cannot go for (creative, an observer).
     */
    public void onHurtByPlayer(int playerId) {
    }

    /**
     * Called when the entity dies.
     */
    @Override
    protected abstract void onDeath();

    /** The clip clock SBE renderers sample animation time from. */
    public FrozenEntityClipClock getClipClock() { return clipClock; }

    // Getters
    public float getMoveSpeed() { return moveSpeed; }
    public boolean isMoving() { return isMoving; }
    public float getLegHeight() { return legHeight; }

    /** In place of what was cut: what it would have sent, and who was credited. */
    protected void sent(String what) { }
    protected void credited(int player, float dealt, boolean killed, DamageSource source) { }
    protected void struck(float dealt, DamageSource source) { }
}
