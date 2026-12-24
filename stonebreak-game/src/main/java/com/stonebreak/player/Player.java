package com.stonebreak.player;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.Inventory;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.items.weapon.WeaponGroup;
import com.stonebreak.items.weapon.CombatRolls;
import com.stonebreak.items.weapon.DamageRoll;
import com.stonebreak.items.weapon.WeaponRules;
import com.stonebreak.items.weapon.WeaponStats;
import com.stonebreak.player.combat.BowController;
import com.stonebreak.player.combat.ManaController;
import com.stonebreak.player.combat.RageTier;
import com.stonebreak.player.combat.StaminaController;
import com.stonebreak.player.combat.arcanist.ArcanistAbilityController;
import com.stonebreak.player.combat.berserker.BerserkerAbilityController;
import com.stonebreak.player.combat.dodge.DodgeController;
import com.stonebreak.player.combat.illusionist.IllusionistAbilityController;
import com.stonebreak.player.combat.ranger.RangerAbilityController;
import com.stonebreak.player.combat.rogue.RogueAbilityController;
import com.stonebreak.player.combat.stealth.StealthController;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.ai.AwarenessController;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.player.interaction.RaycastEngine;
import com.stonebreak.player.state.PhysicsState;
import com.stonebreak.world.World;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector3i;

import static com.stonebreak.player.PlayerConstants.RAGE_T1_DAMAGE_BONUS;
import static com.stonebreak.player.PlayerConstants.RAGE_T3_LIFESTEAL_PCT;
import static com.stonebreak.player.PlayerConstants.SPAWN_X;
import static com.stonebreak.player.PlayerConstants.SPAWN_Y;
import static com.stonebreak.player.PlayerConstants.SPAWN_Z;

/**
 * Master controller for the player. Owns the shared {@link PhysicsState}, the camera,
 * the inventory, and a suite of focused subsystems that each handle one concern
 * (physics, locomotion, combat, interaction, lifecycle). Every publicly-callable
 * behavior on the old monolithic Player class is preserved here as a thin delegate.
 * Controller wiring lives in {@link PlayerControllers}; the per-tick sequencing in
 * {@link PlayerUpdatePipeline}.
 */
public class Player implements com.stonebreak.mobs.sbe.MountHost {
    /** What hangs on the player's sockets (#459): the look's cosmetics and the held object. */
    private final com.stonebreak.mobs.sbe.BodyMounts mounts = new com.stonebreak.mobs.sbe.BodyMounts();

    @Override
    public com.stonebreak.mobs.sbe.BodyMounts mounts() {
        return mounts;
    }


    private final PhysicsState state;
    private final Camera camera;
    private final Inventory inventory;

    // Wired controller suite (physics, locomotion, combat, interaction, lifecycle, RPG)
    private final PlayerControllers c;

    // Per-tick orchestration
    private final PlayerUpdatePipeline updatePipeline;

    // Statistics
    private final PlayerStats stats = new PlayerStats();

    // Entity glossary discoveries
    private final EntityDiscoveries discoveries = new EntityDiscoveries();

    // Entity sight tracking (variant discovery via proximity+FOV)
    private final EntitySightingTracker sightingTracker = new EntitySightingTracker();

    // Fishing
    private com.stonebreak.mobs.entities.FishingBobber activeBobber = null;

    // Water entry splash + surface ripple FX
    private final PlayerWaterEffects waterEffects = new PlayerWaterEffects();

    // Third-person body model
    public enum Perspective { FIRST_PERSON, THIRD_PERSON }
    private Perspective perspective = Perspective.FIRST_PERSON;
    /** What the current attack-animation action is ({@code PlayerStateFlags.ACTION_*}, #458). */
    private int actionKind = com.stonebreak.network.packet.player.PlayerStateFlags.ACTION_SWING;
    private final PlayerBodyAnimation bodyAnimation = new PlayerBodyAnimation();
    /** What this player's cast gestures show in its hand (the Gust cantrip's gathering gust). */
    private final com.stonebreak.mobs.entities.runes.GestureFx gestureFx =
            new com.stonebreak.mobs.entities.runes.GestureFx();
    private final com.stonebreak.vehicles.PlayerRiding riding = new com.stonebreak.vehicles.PlayerRiding();

    public Player(World world) {
        this.state = new PhysicsState();
        this.state.getPosition().set(SPAWN_X, SPAWN_Y, SPAWN_Z);
        this.state.setPreviousY(SPAWN_Y);
        this.camera = new Camera();
        this.inventory = new Inventory();

        this.c = new PlayerControllers(this, world, state, camera, inventory);
        this.updatePipeline = new PlayerUpdatePipeline(this, c, state, camera, stats, waterEffects, bodyAnimation);

        updateDerivedStats();
    }

    public void update() {
        updatePipeline.update();
    }

    public void processMovement(boolean forward, boolean backward, boolean left, boolean right,
                                boolean jump, boolean shift, boolean crouch) {
        boolean moving = forward || backward || left || right;
        boolean sprinting = shift && moving && !c.flight.isFlying()
                            && c.stamina.hasStamina()
                            && !c.stealth.isSprintBlocked(); // cannot sprint while stealthed
        c.stamina.setSprinting(sprinting);
        c.jumpHandler.setCanDoubleJump(c.characterStats.hasFeat("double_jump"));
        float speedMultiplier = c.rangerAbilities.getSpeedMultiplier(this,
                computeIntendedMoveDirection(forward, backward, left, right));
        speedMultiplier *= c.stealth.getMovementMultiplier(this); // stealth movement penalty
        speedMultiplier *= c.effects.movementMultiplier(); // Speed (the Surge cantrip)
        c.movement.processMovement(forward, backward, left, right, jump, shift, crouch, sprinting, speedMultiplier);
    }

    /**
     * Horizontal direction the WASD input is asking for (same camera math as
     * {@link com.stonebreak.player.physics.MovementController}), normalized, or the zero
     * vector when no movement keys are held or the inputs cancel out.
     */
    private Vector3f computeIntendedMoveDirection(boolean forward, boolean backward,
                                                  boolean left, boolean right) {
        Vector3f front = camera.getFront();
        Vector3f rightVec = camera.getRight();
        Vector3f frontDirection = new Vector3f(front.x, 0, front.z);
        Vector3f rightDirection = new Vector3f(rightVec.x, 0, rightVec.z);
        Vector3f intended = new Vector3f();
        if (forward) intended.add(frontDirection);
        if (backward) intended.sub(frontDirection);
        if (right) intended.add(rightDirection);
        if (left) intended.sub(rightDirection);
        if (intended.lengthSquared() > 0.0001f) {
            intended.normalize();
        } else {
            intended.set(0f, 0f, 0f);
        }
        return intended;
    }

    public void updateDerivedStats() {
        c.health.applyNewMaxHealth(c.characterStats.computeMaxHealth());
        c.stamina.setMaxStamina(c.characterStats.computeMaxStamina());
        c.mana.setMaxMana(c.characterStats.computeMaxMana());
        c.mana.setRegenRate(c.characterStats.computeManaRegen());
    }

    public void processMouseLook(float xOffset, float yOffset) {
        camera.processMouseMovement(xOffset, yOffset);
    }

    public void processFlightAscent(boolean shift) { c.flight.processAscent(shift); }
    public void processFlightDescent(boolean shift) { c.flight.processDescent(shift); }

    // Position / state
    public Vector3d getPosition() { return state.getPosition(); }
    public Vector3f getVelocity() { return state.getVelocity(); }
    public void setVelocity(Vector3f velocity) { state.getVelocity().set(velocity); }
    public boolean isOnGround() { return state.isOnGround(); }
    public void setOnGround(boolean onGround) { state.setOnGround(onGround); }

    public void setPosition(double x, double y, double z) {
        state.getPosition().set(x, y, z);
        camera.setPosition(x, y + com.stonebreak.player.PlayerCharacter.get().eyeHeight(), z);
    }

    /** Teleport between temporary scenes without carrying a fall arc or a death state across worlds. */
    public void resetForScene(Vector3dc position) {
        stopBreakingBlock();
        state.setPreviousY(position.y());
        state.setWasFalling(false);
        state.setOnGround(false);
        state.getVelocity().zero();
        c.health.restoreFullHealth();
        c.health.enableSpawnProtection();
        setPosition(position);
    }

    public void setPosition(Vector3dc position) {
        setPosition(position.x(), position.y(), position.z());
    }

    /**
     * Moves the player to an arbitrary position, clearing the motion state a bare
     * {@link #setPosition} would leave stale. Velocity is zeroed so momentum from before
     * the jump doesn't carry over, and the descent arc fall damage is measured against is
     * re-anchored to the destination — otherwise teleporting down a cliff lands as a fall
     * of that whole height. {@code onGround} is cleared because the destination column is
     * usually not loaded yet; physics re-establishes it once terrain arrives.
     */
    public void teleport(double x, double y, double z) {
        riding.onTeleport(this, x, y, z);
        setPosition(x, y, z);
        state.getVelocity().set(0, 0, 0);
        state.setPreviousY(y);
        state.setWasFalling(false);
        state.setOnGround(false);
    }

    // Camera / view / inventory
    public Camera getCamera() { return camera; }

    /** Seat state: in a vehicle, WASD rows and the body sits (see {@link com.stonebreak.vehicles.PlayerRiding}). */
    public com.stonebreak.vehicles.PlayerRiding getRiding() { return riding; }

    /** What the player may not do while held in a Dire Vulture's talons, and the cue when they try. */
    public com.stonebreak.player.combat.ConstrainedGuard getConstrained() { return c.constrained; }
    public Inventory getInventory() { return inventory; }
    public Matrix4f getViewMatrix() { return camera.getViewMatrix(); }

    /** @see Camera#getAbsoluteViewMatrix() */
    public Matrix4f getAbsoluteViewMatrix() { return camera.getAbsoluteViewMatrix(); }

    /** @see Camera#getRenderPosition(org.joml.Vector3f) */
    public Vector3f getRenderPosition(Vector3f dest) { return camera.getRenderPosition(dest); }

    // Fishing
    /**
     * This player's bobber: the replicated shadow of the server bobber it owns (#341). Looked up
     * only while the held rod shows "cast" — the rod state the server syncs — and cached until
     * the shadow despawns, so an idle frame costs nothing.
     */
    public com.stonebreak.mobs.entities.FishingBobber getActiveBobber() {
        if (activeBobber != null && activeBobber.isAlive()) {
            return activeBobber;
        }
        activeBobber = null;
        com.stonebreak.items.ItemStack held = inventory.getSelectedHotbarSlot();
        if (held != null && !held.isEmpty() && held.getItem() == com.stonebreak.items.ItemType.FISHING_ROD
                && com.stonebreak.items.ItemType.FISHING_ROD_STATE_CAST.equals(held.getState())) {
            activeBobber = com.stonebreak.mobs.entities.FishingBobber.findOwnedBy(
                    com.stonebreak.core.Game.getEntityManager(),
                    com.stonebreak.network.MultiplayerSession.localPlayerId());
        }
        return activeBobber;
    }
    public void setActiveBobber(com.stonebreak.mobs.entities.FishingBobber b) { activeBobber = b; }

    // RPG
    public CharacterStats getCharacterStats() { return c.characterStats; }

    // Statistics
    public PlayerStats getStats() { return stats; }

    // Entity glossary
    public EntityDiscoveries getEntityDiscoveries() { return discoveries; }
    public EntitySightingTracker getEntitySightingTracker() { return sightingTracker; }

    // Stamina / mana
    public boolean isSprinting() { return c.stamina.isSprinting(); }
    public float getStamina()    { return c.stamina.getStamina(); }
    public float getMaxStamina() { return c.stamina.getMaxStamina(); }
    public boolean canAffordStamina(float amount) { return c.stamina.canAfford(amount); }
    public boolean consumeStamina(float amount)   { return c.stamina.consume(amount); }
    public float getMana()       { return c.mana.getMana(); }
    public float getMaxMana()    { return c.mana.getMaxMana(); }
    public ManaController getManaController() { return c.mana; }
    public StaminaController getStaminaController() { return c.stamina; }

    // Health / death
    public float getHealth() { return c.health.getHealth(); }
    public float getMaxHealth() { return c.health.getMaxHealth(); }
    public boolean isDead() { return c.health.isDead(); }
    /** True when there is no health left to restore — food can't be eaten then. */
    public boolean isFullHealth() { return getHealth() >= getMaxHealth(); }
    public int getHearts() { return c.health.getHearts(); }
    public void setHealth(float h) { c.health.setHealth(h); }
    public void damage(float amount) {
        if (c.dodge.isInvincible()) return;   // dodge i-frames negate combat damage
        c.berserkerAbilities.getRage().onHitReceived();
        c.health.damage(amount);
        // Stealth break on damage is handled centrally in update() by watching health decrease,
        // so environmental sources (fall, drowning) that call health.damage() directly count too.
    }
    public void heal(float amount) { c.health.heal(amount); }
    public void respawn() {
        c.deathHandler.respawn();
        c.effects.clear(); // buffs end with the life they were cast in
    }

    /**
     * Applies the server-owned health (issue #343; {@code PlayerHealthS2C}). A server-side
     * death marks this player dead; alive while dead here is a respawn the server made (a save
     * that was dead on load). A combat hit builds Rage, as {@link #damage} does locally.
     *
     * @param combatHit the change was a blow from a mob or another player
     */
    public void applyServerHealth(float health, float maxHealth, boolean dead, boolean combatHit) {
        if (!dead && c.health.isDead()) {
            respawn();
        }
        float before = c.health.getHealth();
        c.health.applyServerState(health, maxHealth, dead);
        if (combatHit && c.health.getHealth() < before) {
            c.berserkerAbilities.getRage().onHitReceived();
        }
    }

    /** A push from a blow the server landed (issue #343), added to the velocity in blocks per second. */
    public void applyKnockback(float vx, float vy, float vz) {
        if (c.health.isDead() || !Float.isFinite(vx) || !Float.isFinite(vy) || !Float.isFinite(vz)) {
            return;
        }
        state.getVelocity().add(vx, vy, vz);
    }

    // Attack animation
    public boolean isAttacking() { return c.attack.isAttacking(); }
    /** Starts the swing animation (an attack or a block break: {@code ACTION_SWING}). */
    public void startAttackAnimation() {
        actionKind = com.stonebreak.network.packet.player.PlayerStateFlags.ACTION_SWING;
        c.attack.startAttackAnimation();
    }
    /**
     * Starts the swing animation for a right-click interaction (#458): {@code ACTION_USE} until the interaction turns
     * out to be a placement or a meal ({@link #markAction}).
     */
    public void startUseAnimation() {
        actionKind = com.stonebreak.network.packet.player.PlayerStateFlags.ACTION_USE;
        c.attack.startAttackAnimation();
    }
    /** Names what the current action turned out to be ({@code PlayerStateFlags.ACTION_*}). */
    public void markAction(int action) { actionKind = action; }
    /** The current action's kind ({@code PlayerStateFlags.ACTION_*}); meaningful while {@link #isAttacking()}. */
    public int getActionKind() { return actionKind; }
    /** Starts a weapon swing if the previous one has finished; false while on cooldown. */
    public boolean tryStartAttackSwing() {
        boolean started = c.attack.tryBeginSwing(getAttackSwingSeconds());
        if (started) actionKind = com.stonebreak.network.packet.player.PlayerStateFlags.ACTION_SWING;
        return started;
    }
    public float getAttackAnimationProgress() { return c.attack.getAnimationProgress(); }
    public float getRawAttackAnimationProgress() { return c.attack.getRawAnimationProgress(); }

    /** The selected hotbar stack's item, or null when the hand is empty (#458: drawn on the grip socket). */
    public com.stonebreak.items.Item getHeldItem() {
        if (inventory == null) return null;
        com.stonebreak.items.ItemStack held = inventory.getSelectedHotbarSlot();
        return held == null || held.isEmpty() ? null : held.getItem();
    }

    /** The selected hotbar stack (null = none); its SBO state picks the held sprite's state. */
    public com.stonebreak.items.ItemStack getHeldStack() {
        if (inventory == null) return null;
        com.stonebreak.items.ItemStack held = inventory.getSelectedHotbarSlot();
        return held == null || held.isEmpty() ? null : held;
    }

    // Bow draw
    public BowController getBowController() { return c.bow; }
    /** Starts drawing the bow at the player's Ranged proficiency speed. */
    public void startBowDraw() {
        c.bow.startDrawing(c.characterStats.getProficiency(WeaponGroup.RANGED).attackSpeedMultiplier());
    }
    public boolean isDrawingBow() { return c.bow.isDrawing(); }
    public float getBowDrawProgress() { return c.bow.getDrawProgress(); }
    public String getBowSboState() { return c.bow.getBowSboState(); }

    // Flight
    public boolean isFlying() { return c.flight.isFlying(); }
    public void setFlying(boolean flying) { c.flight.setFlying(flying); }
    public boolean isFlightEnabled() { return c.flight.isFlightEnabled(); }
    public void setFlightEnabled(boolean enabled) { c.flight.setFlightEnabled(enabled); }

    // Spectator
    public boolean isSpectator() { return c.spectator.isActive(); }
    public void setSpectator(boolean active) { c.spectator.setActive(active); }
    public boolean isPlayerInsideSolidBlock() { return c.collisionHandler.isPlayerInsideSolidBlock(); }

    // Water
    public boolean isInWater() { return c.swimming.isInWater(); }
    /** Body touching water, even if eyes aren't submerged — replicated for remote splash/ripple triggering. */
    public boolean isPhysicallyInWater() { return state.isPhysicallyInWater(); }
    public boolean justEnteredWaterThisFrame() { return state.justEnteredWaterThisFrame(); }

    public RaycastEngine getRaycastEngine() { return c.raycastEngine; }

    // Third-person / body animation
    public Perspective getPerspective() { return perspective; }

    public void togglePerspective() {
        perspective = (perspective == Perspective.FIRST_PERSON)
                ? Perspective.THIRD_PERSON
                : Perspective.FIRST_PERSON;
    }

    public boolean isThirdPerson() { return perspective == Perspective.THIRD_PERSON; }

    /** The bed this player sleeps in (as the server announced it), or null. */
    private com.stonebreak.player.sleep.Sleepers.Bed sleepingIn;
    private Perspective perspectiveBeforeSleep;

    public boolean isSleeping() { return sleepingIn != null; }

    private final com.stonebreak.player.sleep.NightRestWatcher nightRest =
            new com.stonebreak.player.sleep.NightRestWatcher();
    private Runnable onSleptThroughNight = () -> { };

    /** Runs when this player wakes from a slept-through night (the Arcanist's rest, #runes). */
    public void setOnSleptThroughNight(Runnable hook) {
        this.onSleptThroughNight = hook == null ? () -> { } : hook;
    }

    /** Once per tick, after {@link #sleepTick}: notices a night slept through. */
    void nightRestTick(float deltaTime) {
        com.stonebreak.world.TimeOfDay time = com.stonebreak.core.Game.getTimeOfDay();
        if (time != null && nightRest.update(isSleeping(), time.getDay(), deltaTime)) {
            onSleptThroughNight.run();
        }
    }

    /**
     * Follows the server's word on whether this player is asleep, once per tick. Lying down steps into the bed's
     * cell (where the sleeping pose is authored from, and where the server expects a sleeper to stay) and shows the
     * body from outside; getting up gives the view back. Returns the bed, or null.
     */
    com.stonebreak.player.sleep.Sleepers.Bed sleepTick(com.stonebreak.player.sleep.Sleepers.Bed bed) {
        if (bed != null && sleepingIn == null) {
            perspectiveBeforeSleep = perspective;
            perspective = Perspective.THIRD_PERSON;
            teleport(bed.centerX(), bed.y(), bed.centerZ());
        } else if (bed == null && sleepingIn != null && perspectiveBeforeSleep != null) {
            perspective = perspectiveBeforeSleep;
        }
        sleepingIn = bed;
        return bed;
    }

    /**
     * Lower-body facing as a model yaw (degrees; the model standard, {@code ModelFacing}). Tracks movement / look
     * direction, smoothed; the base yaw for the third-person body model.
     */
    public float getBodyYaw() { return bodyAnimation.getBodyOrientation().getBodyYaw(); }

    /** Third-person head yaw relative to the body (unclamped: the animation graph's look limits clamp it, #460). */
    public float getThirdPersonHeadYaw() {
        Vector3f front = camera.getFront();
        return bodyAnimation.getBodyOrientation()
                .getHeadYaw(com.openmason.engine.model.ModelFacing.yawToward(front.x, front.z));
    }

    /**
     * Third-person head pitch (unclamped: the animation graph's look limits clamp it, #460). The
     * camera pitch is passed through directly: the body model faces -Z (the model
     * standard), so its base yaw is half a turn from the camera's look yaw, which
     * inverts the head bone's local X axis relative to the camera — so
     * {@code rotateX(cameraPitch)} already tilts the head the same way the camera
     * looks (up→up, down→down).
     */
    public float getThirdPersonHeadPitch() { return bodyAnimation.getBodyOrientation().getHeadPitch(camera.getPitch()); }

    /**
     * This player's body pose (#457): the player animation graph's instance, posed once per tick in model space. The
     * third-person figure, its shadow and the menu preview draw its palette; null before the first tick.
     */
    public com.stonebreak.player.animation.PlayerBodyAnimator getBodyAnimator() { return bodyAnimation.animator(); }

    private static final Vector3f STANDING_STILL = new Vector3f();

    /**
     * Poses the body without the player update: the main menu's preview of the last-played world, where nothing
     * simulates (no {@link #update}), shows the player standing (or flying) where they saved, idle, holding their
     * item and looking where they looked. The look is the camera's own yaw/pitch, never the orbiting shot's view.
     */
    public void animateStandingBody(float dt) {
        Vector3f look = camera.getLookFront();
        bodyAnimation.orient(dt, STANDING_STILL, look, false, 0f);
        PlayerBodyOrientation orientation = bodyAnimation.getBodyOrientation();
        short flags = isFlying()
                ? (short) (com.stonebreak.network.packet.player.PlayerStateFlags.FLYING
                        | com.stonebreak.network.packet.player.PlayerStateFlags.AIRBORNE)
                : (short) com.stonebreak.network.packet.player.PlayerStateFlags.ON_GROUND;
        bodyAnimation.animate(dt, flags, 0f, false, false,
                orientation.getHeadYaw(com.openmason.engine.model.ModelFacing.yawToward(look.x, look.z)),
                orientation.getHeadPitch(camera.getPitch()),
                com.stonebreak.items.held.HeldKind.of(getHeldItem()).graphValue(), 0f,
                com.stonebreak.player.animation.PlayerBodyAnimator.Events.NONE);
    }

    private com.stonebreak.player.animation.FirstPersonPose firstPersonPose;
    private boolean firstPersonChecked;

    /**
     * The first-person pose of this player's body (#462: arms from the body's {@code fp_*} clips), or null while the
     * body is not posed yet or its character has no first-person clips (then nothing is drawn in first person; the
     * shipped SB_Player carries them, pinned by FirstPersonViewTest).
     */
    public com.stonebreak.player.animation.FirstPersonPose firstPersonPose() {
        com.stonebreak.player.animation.PlayerBodyAnimator body = getBodyAnimator();
        if (body == null) return null;
        if (!firstPersonChecked) {
            firstPersonChecked = true;
            if (com.stonebreak.player.animation.FirstPersonPose.available(body.set())) {
                firstPersonPose = new com.stonebreak.player.animation.FirstPersonPose(body.set());
            } else {
                org.slf4j.LoggerFactory.getLogger(Player.class).warn(
                        "The player character has no first-person clips (fp_*): first person draws no arms");
            }
        }
        return firstPersonPose;
    }

    /** Forgets how the body and the first-person arms are posed; the next frame starts over from the character. */
    public void restartBodyAnimation() {
        bodyAnimation.restart();
        if (firstPersonPose != null) {
            firstPersonPose.close();
            firstPersonPose = null;
        }
        firstPersonChecked = false;
    }

    /** {@link #firstPersonPose()} when it holds this frame's pose (first person, body posed), else null. */
    public com.stonebreak.player.animation.FirstPersonPose activeFirstPersonPose() {
        com.stonebreak.player.animation.FirstPersonPose pose = isThirdPerson() ? null : firstPersonPose;
        return pose != null && pose.valid() ? pose : null;
    }

    /** Horizontal speed, blocks per second (the body graph's {@code speed}). */
    public float getHorizontalSpeed() {
        Vector3f vel = state.getVelocity();
        return (float) Math.sqrt(vel.x * vel.x + vel.z * vel.z);
    }

    /**
     * The movement/action flags this player replicates ({@link com.stonebreak.network.packet.player.PlayerStateFlags}):
     * what {@code PlayerStateC2S} reports and what this player's own body animates from, so a remote copy of it
     * poses the same.
     */
    public short stateFlags() {
        short flags = 0;
        if (isSprinting()) flags |= com.stonebreak.network.packet.player.PlayerStateFlags.SPRINTING;
        if (isInWater()) flags |= com.stonebreak.network.packet.player.PlayerStateFlags.SWIMMING;
        if (isPhysicallyInWater()) flags |= com.stonebreak.network.packet.player.PlayerStateFlags.PARTIALLY_IN_WATER;
        if (!isOnGround()) flags |= com.stonebreak.network.packet.player.PlayerStateFlags.AIRBORNE;
        if (isOnGround()) flags |= com.stonebreak.network.packet.player.PlayerStateFlags.ON_GROUND;
        if (isAttacking()) {
            flags |= com.stonebreak.network.packet.player.PlayerStateFlags.ATTACKING;
            flags |= com.stonebreak.network.packet.player.PlayerStateFlags.actionBits(actionKind);
        }
        if ((c.attack.startCount() & 1) != 0) flags |= com.stonebreak.network.packet.player.PlayerStateFlags.SWING;
        if (isDrawingBow()) flags |= com.stonebreak.network.packet.player.PlayerStateFlags.DRAWING_BOW;
        if (getStealth().isStealthed()) flags |= com.stonebreak.network.packet.player.PlayerStateFlags.STEALTHED;
        if (getDodge().isMakingNoise()) flags |= com.stonebreak.network.packet.player.PlayerStateFlags.DODGE_NOISE;
        if (getBreakingBlock() != null) flags |= com.stonebreak.network.packet.player.PlayerStateFlags.MINING;
        // #343: what the server needs to resolve the player's health - flight voids falls and cactus contact, a
        // dodge's i-frames negate blows, Rage T3 heals by lifesteal.
        if (isFlying()) flags |= com.stonebreak.network.packet.player.PlayerStateFlags.FLYING;
        if (getDodge().isInvincible()) flags |= com.stonebreak.network.packet.player.PlayerStateFlags.DODGING;
        if (getBerserkerAbilities().getRage().getTier().atLeast(com.stonebreak.player.combat.RageTier.T3)) {
            flags |= com.stonebreak.network.packet.player.PlayerStateFlags.LIFESTEAL;
        }
        return flags;
    }

    /** Melee stats of the held item ({@link WeaponStats#UNARMED} for an empty hand or non-weapon). */
    public WeaponStats getHeldWeapon() {
        ItemStack held = inventory.getSelectedHotbarSlot();
        if (!held.isEmpty() && held.getItem() instanceof ItemType itemType) {
            return WeaponRules.statsFor(itemType);
        }
        return WeaponStats.UNARMED;
    }

    /**
     * Seconds between swings with the held weapon at the player's proficiency rank in its
     * group, before transient speed bonuses such as Rage.
     */
    public float getAttackSwingSeconds() {
        WeaponStats weapon = getHeldWeapon();
        return weapon.swingSeconds()
            / c.characterStats.getProficiency(weapon.group()).attackSpeedMultiplier();
    }

    /** Multiplier applied to melee damage from the Berserker's Rage tier (T1+ grants increased damage). */
    public float getMeleeDamageMultiplier() {
        RageTier tier = c.berserkerAbilities.getRage().getTier();
        return tier.atLeast(RageTier.T1)
            ? 1f + RAGE_T1_DAMAGE_BONUS
            : 1f;
    }

    /**
     * Resolves a melee hit on {@code target}: applies Rage-scaled damage and, once the hit
     * has landed ({@link #onMeleeHitLanded}), grants Rage, builds the Ranger's Quarry and — at
     * Rage T3 — heals the player via lifesteal. Centralizes melee combat resolution so
     * Berserker bonuses apply uniformly regardless of caller.
     *
     * <p>Targets that cannot take damage get nothing ({@link #isCombatTarget}, #374). On a
     * network shadow the hit is only an intent: the server decides, and its result
     * ({@code KillCreditS2C}) calls {@link #onMeleeHitLanded} with what it applied.
     */
    public void attackEntity(LivingEntity target) {
        if (!isCombatTarget(target)) {
            return;
        }
        WeaponStats weapon = getHeldWeapon();

        // Stealth opener: striking an unaware enemy leaves it flat-footed (so the attack roll below,
        // and any follow-up hit within the window, gains bonus crit chance). On a shadow the
        // effect goes to the server, so this hit's own roll reads the opener directly.
        AwarenessController awareness = target.getAwareness();
        boolean opener = awareness != null
                && awareness.getState() == AwarenessController.AwarenessState.UNAWARE;
        if (opener) {
            target.applyStatusEffect(StatusEffectType.FLAT_FOOTED,
                    c.stealth.getFlatFootedDuration(this), 0f);
        }

        // Roll the weapon's dice. A flat-footed target adds the class crit bonus to the usual crit
        // chance (Rogue = 1.0 → guaranteed). Rage scales the total, and on a crit the Rogue's
        // Momentum (if any) amplifies it further and applies its tier debuff.
        float bonusCrit = opener || target.hasStatusEffect(StatusEffectType.FLAT_FOOTED)
                ? c.stealth.getFlatFootedCritBonus(this) : 0f;
        DamageRoll roll = CombatRolls.attack(weapon.dice(), bonusCrit).times(getMeleeDamageMultiplier());
        if (roll.crit()) {
            roll = roll.times(c.rogueAbilities.onCritLanded(this, target));
        }

        // Invulnerability after a hit only blocks the same weapon; keyed on the held item's id,
        // as the server's ServerInventory.heldItemId() keys it for a replicated target.
        ItemStack held = inventory.getSelectedHotbarSlot();
        int weaponId = held.isEmpty() ? BlockType.AIR.getId() : held.getBlockTypeId();
        float healthBefore = target.getHealth();
        if (!target.damage(roll, LivingEntity.DamageSource.PLAYER, weapon.damageType(), weaponId, null, true)) {
            return; // i-frames or a dead target: nothing pays out, stealth holds
        }
        // Attacking breaks stealth — except a strike on an unaware target, which keeps it if the
        // blow kills (#321): that is judged on the hit's result, here for a local target and
        // from the server's KillCreditS2C for a shadow (HitResultFeedback).
        if (!opener) {
            c.stealth.onAttack(this);
        }
        if (target.isNetworkShadow()) {
            return; // the server's result lands the hit's effects
        }
        if (target.isAlive()) {
            c.stealth.onAttack(this);
        }
        float dealt = healthBefore - Math.max(0f, target.getHealth());
        if (dealt > 0f) {
            onMeleeHitLanded(target, dealt);
        }
    }

    /**
     * A melee hit that actually dealt {@code dealt} damage: grants Rage, registers the hit for
     * the Ranger's Quarry and, at Rage T3, heals by lifesteal. {@code target} may be null when
     * the copy is already gone (the Rage and lifesteal still apply).
     */
    public void onMeleeHitLanded(LivingEntity target, float dealt) {
        c.berserkerAbilities.getRage().onMeleeHitDealt();
        if (target != null) {
            c.rangerAbilities.onPlayerMeleeHit(this, target);
        }
        if (c.berserkerAbilities.getRage().getTier().atLeast(RageTier.T3)) {
            heal(dealt * RAGE_T3_LIFESTEAL_PCT);
        }
    }

    /**
     * Whether a swing or ability may resolve against {@code entity}: alive, and not a decoy or —
     * unless the world allows PvP (#343) — another player. Hits on those deal no damage, so they
     * must not pay out Rage, lifesteal, Quarry or stealth effects (#374); the server refuses them too.
     */
    public static boolean isCombatTarget(LivingEntity entity) {
        return entity != null && entity.isPlayerAttackable();
    }

    /** The entities in {@code entityManager} an ability may hit ({@link #isCombatTarget}). */
    public static java.util.List<LivingEntity> combatTargets(
            com.stonebreak.mobs.entities.EntityManager entityManager) {
        return entityManager.getLivingEntities().stream().filter(Player::isCombatTarget).toList();
    }

    // Berserker
    public BerserkerAbilityController getBerserkerAbilities() { return c.berserkerAbilities; }

    // Ranger
    public RangerAbilityController getRangerAbilities() { return c.rangerAbilities; }

    // Arcanist
    public ArcanistAbilityController getArcanistAbilities() { return c.arcanistAbilities; }

    /** The arm gesture this player's body plays (a cast's wind-up), replicated with its state. */
    public com.stonebreak.player.animation.PlayerGesture gesture() { return c.arcanistAbilities.gesture(); }

    /** Shows this frame's gesture in the hand as this player sees it (after the body is posed). */
    void updateGestureFx(float dt) {
        com.stonebreak.player.animation.PlayerGesture g = gesture();
        org.joml.Vector3d palm = g == com.stonebreak.player.animation.PlayerGesture.NONE ? null
                : gestureFx.gatherPoint(this, g, new org.joml.Vector3d());
        boolean firstPerson = activeFirstPersonPose() != null;
        // A cone (Ember's flame, Splash's spray) blows along the ray its sweeps strike along.
        org.joml.Vector3d coneFrom = null;
        org.joml.Vector3f coneDir = null;
        if (com.stonebreak.mobs.entities.runes.GestureFx.throwsCone(g)) {
            coneFrom = new org.joml.Vector3d();
            coneDir = com.stonebreak.player.combat.arcanist.NetworkRuneLauncher.coneRay(this, g.cone().range(),
                    coneFrom, new org.joml.Vector3f());
        }
        // The Glint cantrip's light rune climbs the arm.
        com.stonebreak.rendering.models.entities.BodySockets.LeftArm arm =
                g == com.stonebreak.player.animation.PlayerGesture.CAST_LIGHT
                        ? com.stonebreak.rendering.models.entities.BodySockets.leftArm(this) : null;
        gestureFx.update(dt, g, palm,
                firstPerson ? com.stonebreak.mobs.entities.runes.GestureFx.FIRST_PERSON_SCALE : 1f, firstPerson,
                coneFrom, coneDir, arm);
    }

    /** Timed buffs on this player (Speed from the Surge cantrip). */
    public com.stonebreak.player.effects.PlayerEffects getEffects() { return c.effects; }

    /** The Arcanist's runes: the fresh and stable pools and the spell slots. */
    public com.stonebreak.player.combat.magic.runes.RunePouch getRunePouch() { return c.runePouch; }

    // Illusionist
    public IllusionistAbilityController getIllusionistAbilities() { return c.illusionistAbilities; }

    // Rogue
    public RogueAbilityController getRogueAbilities() { return c.rogueAbilities; }
    public boolean tryCastMirroredDeceit() { return c.illusionistAbilities.tryCastMirroredDeceit(this); }
    public boolean tryCastFracture() { return c.illusionistAbilities.tryCastFracture(this); }

    /** True while any class ability is driving the player and movement input should be suppressed. */
    public boolean isAbilityMovementLocked() {
        return c.berserkerAbilities.isMovementLocked() || c.rangerAbilities.isMovementLocked()
            || c.dodge.isMovementLocked();
    }

    // Dodge (universal)
    public DodgeController getDodge() { return c.dodge; }
    /** Hurt flash, low-health pulse and camera jolt (the HUD's {@code hurt} root reads it). */
    public com.stonebreak.player.combat.DamageFeedback getDamageFeedback() { return c.damageFeedback; }

    /**
     * Triggers a dodge dash in the direction the WASD input is currently asking for (or backward
     * when no movement key is held). Resolves the intended direction from the same camera-relative
     * math as movement so the dash follows live input, not residual momentum.
     */
    public boolean tryDodge(boolean forward, boolean backward, boolean left, boolean right) {
        return c.dodge.tryDodge(this, computeIntendedMoveDirection(forward, backward, left, right));
    }

    // Stealth (universal)
    public StealthController getStealth() { return c.stealth; }

    // Block interaction
    public Vector3i raycast() { return c.raycastEngine.raycast(); }
    public void placeBlock() { c.blockPlacer.placeBlock(); }
    public void startBreakingBlock() { c.blockBreaker.startBreaking(); }
    public void stopBreakingBlock() { c.blockBreaker.stopBreaking(); }
    public Vector3i getBreakingBlock() { return c.blockBreaker.getBreakingBlock(); }
    public float getBreakingProgress() { return c.blockBreaker.getBreakingProgress(); }
    public boolean attemptDropItemInFront(ItemStack itemToDrop) {
        return c.itemDropInteraction.attemptDropItemInFront(itemToDrop);
    }

    // Lifecycle
    public void giveStartingItems() { c.spawnService.giveStartingItems(); }
    public void prepareServerCreatedCharacter() { c.spawnService.prepareServerCreatedCharacter(); }
    public void setLoadedFromSave(boolean loaded) { c.spawnService.setLoadedFromSave(loaded); }

    public void setWorld(World world) {
        c.setWorld(world);
    }
}
