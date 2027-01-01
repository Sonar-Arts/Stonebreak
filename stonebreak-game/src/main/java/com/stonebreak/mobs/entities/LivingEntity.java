package com.stonebreak.mobs.entities;

import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.LivingAbi;
import com.stonebreak.abi.LivingAbi.sbg_entity_state;
import com.stonebreak.abi.Scratch;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import com.stonebreak.audio.MobSounds;
import com.stonebreak.world.World;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.weapon.DamageRoll;
import com.stonebreak.items.weapon.DamageType;
import com.stonebreak.mobs.entities.ai.AwarenessController;
import com.stonebreak.mobs.entities.ai.MobAI;
import com.stonebreak.mobs.entities.status.StatusEffectType;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * A creature, or a figure that is hit like one. What all of them share is libstonebreak's ({@code stonebreak/living.h}): what a blow comes to, lasting
 * effects, being pushed, jumping, and the order of a tick ({@code sbg_living_update}: friction, effects, what it thinks, its animation's clock). A
 * species says here what is its own: what it thinks with, what it does when it is hurt or dies, what it drops, how it looks.
 */
public abstract class LivingEntity extends Entity {
    /** Weapon id of a hit that was not a melee swing (arrows, spells, abilities, damage over time). */
    public static final int NO_WEAPON = LivingAbi.SBG_BLOW_NO_WEAPON;

    /**
     * This mob's AI controller, or null for AI-less living entities (remote
     * players, decoys). Subclasses assign one in their constructor; the shared
     * update loop, renderer, save system and network replication all consume it
     * through {@link #getAI()}.
     */
    protected MobAI mobAI;
    /** Client: the graph-animated body (#460), built on the first visual update of a graph-animated type. */
    private com.stonebreak.mobs.sbe.MobBodyAnimator bodyAnimator;
    private boolean bodyAnimatorUnavailable;
    /** Client: the body of a mob whose named clips fade into each other ({@link #clipFadeSeconds}). */
    private com.stonebreak.mobs.sbe.ClipBodyAnimator clipBody;
    private final Vector3d graphPrevPosition = new Vector3d();

    /** The clock its animations run by: the one half goes on with every tick, the other begins again with each state of its AI. */
    protected final EntityClipClock clipClock = new EntityClipClock(state());

    /**
     * Footsteps, sized from this mob's own dimensions. Lives here rather than in each mob class so
     * that every mob has them and no mob has to remember to tick them; null for entities that
     * make none.
     */
    protected final MobSounds footsteps;

    /** Appearance variant rendered from the SBE asset (case-insensitive). */
    protected String textureVariant = "Default";


    /**
     * Optional per-enemy stealth awareness (sight/sound detection driving UNAWARE/SUSPICIOUS/
     * ALERTED/SEARCHING, #321). Null on entities that don't react to a stealthed player; subclasses opt in by
     * assigning one. Exposed so the combat and UI layers can query any entity generically.
     */
    private AwarenessController awareness;

    /**
     * Creates a new living entity at the specified position.
     */
    public LivingEntity(World world, Vector3dc position, EntityType type) {
        super(world, position, type);
        tellTraits();
        this.footsteps = hasFootsteps() ? MobSounds.forEntity(world, this) : null;
    }

    /**
     * Whether this entity makes stride-counted footstep noises as it walks ({@link MobSounds}).
     * True for anything with feet; player figures are the exception — they step on their gait
     * clock's foot contacts instead, as the local player does ({@code RemotePlayer}).
     */
    protected boolean hasFootsteps() {
        return true;
    }

    /** One tick ({@code sbg_living_update}), which comes back for {@link #applyPhysics} and {@link #updateAI}. */
    @Override
    public void update(float deltaTime) {
        called(LivingAbi.sbg_living_update(handle(), deltaTime));
    }

    /** Steps are heard where it is drawn: here for a creature of a world that only shows, from the shadow for a server's. */
    void soundSteps() {
        if (footsteps != null) footsteps.updateSounds(this);
    }

    @Override
    void tellTraits() {
        sbg_entity_state.set_max_step_up(state(), getMaxStepUp());
        sbg_entity_state.set_glide_sink(state(), getGlideSinkSpeed());
        sbg_entity_state.set_max_glide_drop(state(), getMaxGlideDrop());
    }

    /**
     * Runs this entity's AI for one tick. The default drives the shared mob
     * framework: stealth awareness perceives first, so the {@link MobAI}'s
     * awareness-driven behaviours (investigate, pursue, search) act on this
     * tick's state. Subclasses with
     * bespoke behaviour may override.
     */
    protected void updateAI(float deltaTime) {
        EntityHost.check(com.stonebreak.abi.MindsAbi.sbg_entity_think(handle(), deltaTime));
    }

    /** Off the ground, as fast as {@link #setJumpVelocity} says; nothing without ground. */
    public void jump() {
        LivingAbi.sbg_living_jump(handle());
    }

    /**
     * A swim stroke: up through the water it is in, with the strength of its jump and never less than what takes it over a bank. Floating it is hardly
     * under, so a gentle paddle would lift it a few centimetres and leave it there.
     */
    public void swimUp() {
        LivingAbi.sbg_living_swim_up(handle());
    }

    /** How high a swim stroke carries it, in blocks: what a shore must be within. */
    public float getSwimStrokeReach() {
        return LivingAbi.sbg_living_stroke_height(handle());
    }

    /** How high its jump carries it, in blocks; its routes climb no higher. */
    public float getJumpApexHeight() {
        return LivingAbi.sbg_living_jump_height(handle());
    }

    /** Upward, in blocks per second: it reaches v * v / 80 blocks. 10.5 clears a whole block from a stand, which 8.5 would not. */
    protected void setJumpVelocity(float velocity) {
        sbg_entity_state.set_jump_velocity(state(), velocity);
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

    /** @return whether the hit counted */
    public boolean damage(float amount, DamageSource source) {
        return damage(amount, source, null, true);
    }

    /**
     * A blow. After it the creature is safe from the same weapon for half a second, and from the same source for what is no weapon. A shadow is not
     * changed: the server is asked to do it.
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
        return Blows.hit(this, roll, source, type, weaponId, attackerPos, creditLocalPlayer, kind);
    }

    /**
     * The local player's hit of a given {@link HitKind} — on a network shadow the kind tells
     * the server which rules validate the intent (melee reach/cooldown/weapon vs an ability
     * profile). Off a shadow it behaves like {@link #damage(float, DamageSource)}.
     */
    public boolean damage(float amount, DamageSource source, HitKind kind) {
        return Blows.hit(this, DamageRoll.plain(amount), source, source.defaultDamageType(), NO_WEAPON, null, true, kind);
    }

    /**
     * The {@code weaponId} of an Electricity rune's jump: its own invulnerability key, so a jump landing just before
     * the spell itself reaches a creature does not swallow that stronger hit.
     */
    public static final int CHAIN_JUMP = LivingAbi.SBG_BLOW_JUMP;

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
        applyStatusEffect(type, duration, magnitude, -1);
    }

    /**
     * As {@link #applyStatusEffect(StatusEffectType, float, float)}, crediting a DOT's ticks to the player
     * {@code creditPlayerId} (server-side: the caster sees each tick's number and gets the kill).
     */
    public void applyStatusEffect(StatusEffectType type, float duration, float magnitude, int creditPlayerId) {
        called(LivingAbi.sbg_living_affect(handle(), type.ordinal(), duration, magnitude, creditPlayerId));
    }

    /** The active status effects as a {@link com.stonebreak.mobs.entities.status.StatusEffectBits} set. */
    public int getStatusEffectBits() {
        return LivingAbi.sbg_living_effects(handle());
    }

    /**
     * Client shadow: adopts the server's replicated health fraction and active status effects
     * (#371). Health is set directly — the shadow never dies from it; the despawn does that.
     */
    public void applyNetworkStatus(float healthFraction, int statusBits) {
        float fraction = healthFraction > 0f ? Math.min(1f, healthFraction) : 0f;
        setHealth(fraction * getMaxHealth());
        sbg_entity_state.set_effect_bits(state(), com.stonebreak.mobs.entities.status.StatusEffectBits.sanitize(statusBits));
    }

    /** So much of them passes; {@link #update} does it. */
    void updateStatusEffects(float deltaTime) {
        called(LivingAbi.sbg_living_effects_pass(handle(), deltaTime));
    }

    /** Removes any active status effect of the given type (no-op if absent). */
    public void removeStatusEffect(StatusEffectType type) {
        LivingAbi.sbg_living_cure(handle(), type.ordinal());
    }

    /** True while a status effect of the given type is active. */
    public boolean hasStatusEffect(StatusEffectType type) {
        return com.stonebreak.mobs.entities.status.StatusEffectBits.has(getStatusEffectBits(), type);
    }

    /** Magnitude of the active effect of the given type, or {@code 0f} if none is active. */
    public float getStatusEffectMagnitude(StatusEffectType type) {
        return LivingAbi.sbg_living_strength(handle(), type.ordinal());
    }

    /** True while any STUNNED effect is active — suppresses AI updates. */
    public boolean isStunned() {
        return hasStatusEffect(StatusEffectType.STUNNED);
    }

    /** True while any ROOT (or STUNNED — stun implies immobility) effect is active. */
    public boolean isRooted() {
        return hasStatusEffect(StatusEffectType.ROOT) || isStunned();
    }

    /**
     * Combined multiplier applied to incoming damage from {@code source}: Armor Break composed with Exposed
     * (multiplicative across the two debuff types, max-of-magnitude within each); magical sources are
     * additionally amplified by any active Amplified debuff. A spell mark is not in it: a hit uses that up.
     */
    public float getIncomingDamageMultiplier(DamageSource source) {
        return LivingAbi.sbg_living_harm_factor(handle(), source.ordinal());
    }

    /** Multiplier applied to movement speed; {@code 1.0} with no Cripple active, lower otherwise. */
    public float getMoveSpeedMultiplier() {
        return LivingAbi.sbg_living_speed_factor(handle());
    }

    /** Beside everything else, what all harm is multiplied by: 0 for what cannot be hurt. */
    protected void setHarmFactor(float factor) { sbg_entity_state.set_damage_factor(state(), factor); }

    /** XP awarded to the player when this entity is killed. Override in subclasses. */
    public int getXpReward() { return 0; }

    /** This entity's stealth awareness component, or null if it doesn't track the player. */
    public AwarenessController getAwareness() { return awareness; }

    /** It notices players with these from now on; null: every player is in plain sight. */
    protected void setAwareness(AwarenessController awareness) {
        this.awareness = awareness;
        EntityHost.check(com.stonebreak.abi.MindsAbi.sbg_entity_notice(handle(), awareness == null ? MemorySegment.NULL : awareness.handle()));
    }

    /** Whether a wall, and whether floor or ceiling stopped it when it last flew ({@code AirborneMotion}). */
    public boolean isBlockedAcross() { return sbg_entity_state.get_blocked_across(state()) != 0; }
    public boolean isBlockedUpOrDown() { return sbg_entity_state.get_blocked_up(state()) != 0; }
    public void setBlocked(boolean across, boolean upOrDown) {
        sbg_entity_state.set_blocked_across(state(), across ? 1 : 0);
        sbg_entity_state.set_blocked_up(state(), upOrDown ? 1 : 0);
    }

    /**
     * The one player this mob is set on, whoever else is closer, or
     * {@link com.stonebreak.mobs.entities.ai.behavior.PlayerLocator#NEAREST} for none (the usual
     * case). A stalker that picked its victim overrides this.
     */
    public int lockedTargetPlayerId() { return com.stonebreak.mobs.entities.ai.behavior.PlayerLocator.NEAREST; }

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

    /** Where whoever hit it last stood; null when that is not known. */
    public Vector3d getLastAttackerPosition() {
        try (Scratch s = Scratch.open()) {
            MemorySegment at = s.bytes(24);
            if (called(LivingAbi.sbg_living_attacker(handle(), at)) == 0) return null;
            return new Vector3d(at.getAtIndex(ValueLayout.JAVA_DOUBLE, 0), at.getAtIndex(ValueLayout.JAVA_DOUBLE, 1), at.getAtIndex(ValueLayout.JAVA_DOUBLE, 2));
        }
    }

    /** Panics for {@code duration} seconds, or for as long as it did already. */
    public void setBewildered(float duration) { LivingAbi.sbg_living_bewilder(handle(), duration); }

    /** Whom it attacks next, whatever it would choose; forgotten when the panic ends. */
    public void setForcedAttackTarget(LivingEntity target) {
        forcedTarget = target;
        LivingAbi.sbg_living_turn_on(handle(), target == null ? MemorySegment.NULL : target.handle());
    }

    public boolean isBewildered() { return LivingAbi.sbg_living_bewildered(handle()) != 0; }

    public LivingEntity getForcedAttackTarget() {
        if (LivingAbi.sbg_living_victim(handle()) == GameAbi.SBG_NONE) forcedTarget = null;
        return forcedTarget;
    }
    private LivingEntity forcedTarget;

    /**
     * Whether this mob counts {@code other} as one of its own — never fights it, never shoots it.
     * By default a mob's own kind; goblins draw the line by pack and camp instead.
     */
    public boolean isAllyOf(LivingEntity other) { return other != null && other.getType() == getType(); }

    /**
     * The world-space horizontal direction this entity's model front points,
     * derived from the current yaw and the type's model yaw offset. Used by sight cones and any forward probing.
     */
    public Vector3f getForwardDirection() {
        return com.openmason.engine.model.ModelFacing.forward(getYaw(), new Vector3f());
    }

    /** Pushed away from whoever hit it last, if that is known: never from a guess. */
    protected void applyPlayerKnockback() {
        called(LivingAbi.sbg_living_recoil(handle()));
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
        called(LivingAbi.sbg_living_push(handle(), horizontalDirection.x, horizontalDirection.y, horizontalDirection.z, horizontalForce, verticalForce));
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

    /**
     * Gets the items this entity should drop when it dies.
     */
    public abstract ItemStack[] getDrops();

    /** This mob's AI controller, or null for AI-less living entities. */
    public MobAI getAI() { return mobAI; }

    /** The clip clock SBE renderers sample animation time from. */
    public EntityClipClock getClipClock() { return clipClock; }

    /** Appearance variant rendered from the SBE asset. */
    public String getTextureVariant() { return textureVariant; }

    /**
     * Swaps this entity's appearance variant (e.g. a sheared sheep's
     * {@code "Sheared"} SBE variant). Authoritative mutations go through
     * {@code Sheep.shear()}; the client applies replicated changes to its
     * shadows through this setter.
     */
    public void setTextureVariant(String textureVariant) {
        this.textureVariant = textureVariant;
    }

    /** Client shadow: apply the server's replicated animation state to the (otherwise frozen) AI. */
    @Override
    public void applyNetworkState(String sbeStateName) {
        if (mobAI != null) {
            mobAI.setState(com.stonebreak.mobs.sbe.MobStateMapping.behaviorState(getType(), sbeStateName));
        }
    }

    /**
     * Client shadow: keep the animation clock running so the current clip plays, and advance the
     * AI state timer so one-shot clips (sampled from {@code MobAI.getStateTimer()}) animate.
     */
    @Override
    public void updateClientVisuals(float deltaTime) {
        // One native call advances both halves: the continuous clock, and the AI state clock
        // (MobAI.advanceClientClock) so one-shot clips play through.
        clipClock.advance(deltaTime, mobAI != null ? deltaTime : 0.0f);
        if (footsteps != null) {
            footsteps.updateSounds(this); // stride from the interpolated position
        }
        animateGraphBody(deltaTime);
        puffRot(deltaTime);
    }

    /** {@link #update} already ran the clocks here: only the body's pose and the rot are left to a shadow. */
    @Override
    public void updateSceneVisuals(float deltaTime) {
        animateGraphBody(deltaTime);
        puffRot(deltaTime);
    }

    /** Seconds between the rot puffs of a creature a Blight spell is eating at. */
    static final float ROT_PUFF_INTERVAL = 0.6f;
    private float rotPuffTimer;

    /** Client shadow: while the server says it is rotting (BLIGHTED), puffs of rot rise off it until it is cleansed. */
    private void puffRot(float deltaTime) {
        if (!hasStatusEffect(StatusEffectType.BLIGHTED)) {
            rotPuffTimer = 0f; // the first puff of a new rot comes at once
            return;
        }
        rotPuffTimer -= deltaTime;
        if (rotPuffTimer > 0f) return;
        rotPuffTimer = ROT_PUFF_INTERVAL;
        java.util.Random rng = random();
        double spread = Math.max(0.05, getWidth() * 0.4); // nextDouble needs a non-empty range
        com.stonebreak.mobs.entities.runes.RuneSpellFx.rot(
                getX() + rng.nextDouble(-spread, spread),
                getY() + getHeight() * rng.nextDouble(0.3, 0.9),
                getZ() + rng.nextDouble(-spread, spread));
    }

    /**
     * Poses a graph-animated mob (#460, {@link com.stonebreak.mobs.sbe.MobAnimationSet}) for the frame: client only
     * (the server never draws), from the replicated behaviour state and the interpolated displacement.
     */
    private void animateGraphBody(float deltaTime) {
        if (mobAI == null) return;
        if (bodyAnimatorUnavailable) {
            animateClipBody(deltaTime);
            return;
        }
        if (bodyAnimator == null) {
            com.stonebreak.mobs.sbe.MobAnimationSet set = com.stonebreak.mobs.sbe.MobAnimationSet.of(getType());
            if (set == null) {
                bodyAnimatorUnavailable = true;
                animateClipBody(deltaTime);
                return;
            }
            bodyAnimator = new com.stonebreak.mobs.sbe.MobBodyAnimator(set);
            graphPrevPosition.set(getX(), getY(), getZ());
        }
        double dx = getX() - graphPrevPosition.x, dz = getZ() - graphPrevPosition.z;
        graphPrevPosition.set(getX(), getY(), getZ());
        float groundSpeed = deltaTime > 0f ? (float) Math.sqrt(dx * dx + dz * dz) / deltaTime : 0f;
        try {
            bodyAnimator.update(deltaTime, groundSpeed, getMoveSpeed(), getScale().y, mobAI.getCurrentState(),
                    mobAI.getCurrentState() == com.stonebreak.mobs.entities.ai.MobBehaviorState.SWIMMING
                            || isInWater());
        } catch (RuntimeException e) {
            // Never take the frame down for a pose: this mob goes back to its named clips.
            org.slf4j.LoggerFactory.getLogger(LivingEntity.class)
                    .error("{}: graph animation failed; named clips from now on", getType(), e);
            bodyAnimator.close();
            bodyAnimator = null;
            bodyAnimatorUnavailable = true;
        }
    }

    /** How long one named clip takes to become the next, in seconds; 0 cuts from one to the other. */
    protected float clipFadeSeconds() {
        return 0f;
    }

    /** Poses a mob on named clips that fade into each other; nothing for one whose clips cut. */
    private void animateClipBody(float deltaTime) {
        float fade = clipFadeSeconds();
        if (fade <= 0f) return;
        if (clipBody == null) {
            com.openmason.engine.entity.model.EntityAsset asset =
                    com.stonebreak.mobs.sbe.SbeEntityRegistry.get(getType().getSbeObjectId());
            if (asset == null) return;
            clipBody = new com.stonebreak.mobs.sbe.ClipBodyAnimator(asset, getTextureVariant(), fade);
        }
        clipBody.update(deltaTime, com.stonebreak.mobs.sbe.MobStateMapping.sbeState(getType(), mobAI.getCurrentState()),
                mobAI.clipTime());
    }

    /** This frame's pose in model space, or null for a mob drawn straight from its named clip. */
    public com.openmason.engine.rig.JointPalette posedBody() {
        if (graphBody() != null) return graphBody().palette();
        return clipBody != null ? clipBody.palette() : null;
    }

    /** What the graph says of the look of {@link #posedBody}; null for the plain one. */
    public com.openmason.engine.rendering.model.draw.ModelAppearance bodyAppearance() {
        return graphBody() != null ? graphBody().appearance() : null;
    }

    /** This mob's graph-animated body (#460), or null: not graph-animated, or not posed on this side yet. */
    public com.stonebreak.mobs.sbe.MobBodyAnimator graphBody() {
        return bodyAnimator != null && bodyAnimator.posed() ? bodyAnimator : null;
    }

    @Override
    public void onRemovedFromWorld() {
        restartBodyAnimation();
    }

    /** Forgets how the body is posed; the next frame starts over from the model as it is now. */
    public void restartBodyAnimation() {
        bodyAnimatorUnavailable = false;
        if (clipBody != null) {
            clipBody.close();
            clipBody = null;
        }
        if (bodyAnimator != null) {
            bodyAnimator.close();
            bodyAnimator = null;
        }
    }

    // Getters
    public float getMoveSpeed() { return sbg_entity_state.get_move_speed(state()); }
    public void setMoveSpeed(float speed) { sbg_entity_state.set_move_speed(state(), speed); }
    public boolean isMoving() { return sbg_entity_state.get_moving(state()) != 0; }
    /** From the ground to the bottom of its body. */
    public float getLegHeight() { return sbg_entity_state.get_leg_height(state()); }
    protected void setLegHeight(float legs) { sbg_entity_state.set_leg_height(state(), legs); }

    /**
     * What hits are tested against — arrows, bolts, swings and targeting: the rendered model,
     * turned to the way the entity faces. {@link #getBoundingBox()} stays the movement body
     * (walls, gaps, shoving), which a long or tall model would wedge into doorways. Falls back
     * to that body when no model is registered.
     */
    public BoundingBox getHitBox() {
        tellHitBox();
        return box((h, out) -> called(LivingAbi.sbg_entity_hit_box(h, out)));
    }

    /** The box that rays find it by: that of its model at rest, as it is drawn now. */
    void tellHitBox() {
        sbg_entity_state.set_lift(state(), renderLift());
        sbg_entity_state.set_hit_yaw(state(), modelYaw());
        HitModel before = hitModel;
        ModelBounds model = hitModel();
        if (before == hitModel) return;
        try (Scratch s = Scratch.open()) {
            LivingAbi.sbg_entity_model_box(handle(), model == null ? MemorySegment.NULL
                : s.floats(model.minX(), model.minY(), model.minZ(), model.maxX(), model.maxY(), model.maxZ()));
        }
    }

    /** The model bounds {@link #hitModel} last found, and what for. */
    private record HitModel(String objectId, String variant, int version, ModelBounds bounds) {}
    private HitModel hitModel;

    /** The bounds of the model this entity is drawn with, or null without one; looked up again when it changes. */
    ModelBounds hitModel() {
        String objectId = modelObjectId();
        int version = ModelBounds.version();
        HitModel known = hitModel;
        if (known == null || known.version != version || !java.util.Objects.equals(known.objectId, objectId)
                || !java.util.Objects.equals(known.variant, textureVariant)) {
            known = new HitModel(objectId, textureVariant, version, ModelBounds.of(objectId, textureVariant));
            hitModel = known;
        }
        return known.bounds;
    }

    /** The SBE model this entity is drawn with, or null for none. */
    protected String modelObjectId() { return getType().getSbeObjectId(); }

    /** The heading, in degrees, the renderer turns this entity's model to. */
    protected float modelYaw() { return getYaw(); }


    /**
     * Enumeration of damage sources for damage handling.
     */
    public enum DamageSource {
        UNKNOWN,
        PLAYER,
        ENVIRONMENT,
        FALL,
        DROWNING,
        FIRE,
        EXPLOSION,
        ARROW,
        BLEED,
        /** Player-cast spell damage. Credits the player and interacts with Amplified/Spellmarked. */
        ARCANE,
        /**
         * One mob attacking another — a goblin hunting a sheep. Never credits a player, never
         * alerts the victim's stealth awareness (that assumes a player attacker), and a kill makes
         * no death noise. MUST stay last: sources travel the wire as their ordinal.
         */
        MOB;

        /**
         * Whether this source counts as magical for the Amplified debuff. Only ARCANE for
         * now — FIRE (staff bolts, burning DOT) is deliberately excluded to leave existing
         * balance untouched.
         */
        public boolean isMagical() {
            return this == ARCANE;
        }

        /** Damage type of a hit from this source when the caller names none. */
        public DamageType defaultDamageType() {
            return switch (this) {
                case ARROW -> DamageType.PIERCING;
                case FIRE -> DamageType.FIRE;
                case ARCANE -> DamageType.ARCANE;
                default -> DamageType.UNTYPED;
            };
        }
    }
}
