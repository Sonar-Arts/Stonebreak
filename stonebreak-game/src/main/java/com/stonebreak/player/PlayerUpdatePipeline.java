package com.stonebreak.player;

import com.stonebreak.core.Game;
import com.stonebreak.player.combat.RageTier;
import com.stonebreak.player.state.PhysicsState;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3f;

import static com.stonebreak.player.PlayerConstants.RAGE_T2_ATTACK_SPEED_BONUS;

/**
 * Per-tick orchestration of the player's controllers. Sequences the death check,
 * chunk-readiness hold, water state and effects, gravity/integration/ground check,
 * camera placement, class abilities, combat timers, body animation, audio and fall
 * damage in a fixed order. {@link Player} delegates {@link Player#update()} here
 * and keeps construction, state and the facade accessors.
 */
final class PlayerUpdatePipeline {

    private final Player player;
    private final PlayerControllers c;
    private final PhysicsState state;
    private final Camera camera;
    private final PlayerStats stats;
    private final PlayerWaterEffects waterEffects;
    private final PlayerBodyAnimation bodyAnimation;
    private float lastHealthForStealth; // tracks health between frames to detect any damage taken
    /** The body's animation events: step sounds and the player asset's notify-named FX/sounds. */
    private final com.stonebreak.player.animation.PlayerBodyAnimator.Events bodyEvents =
            new com.stonebreak.player.animation.PlayerBodyAnimator.Events() {
                @Override
                public void footstep() {
                    com.stonebreak.audio.PlayerSounds sounds = Game.getPlayerSounds();
                    if (sounds != null) sounds.playFootstep(state.getPosition());
                }

                @Override
                public void event(String name) {
                    com.stonebreak.player.animation.PlayerAnimEvents.assetEvent(name, state.getPosition());
                }
            };

    PlayerUpdatePipeline(Player player, PlayerControllers controllers, PhysicsState state, Camera camera,
                         PlayerStats stats, PlayerWaterEffects waterEffects, PlayerBodyAnimation bodyAnimation) {
        this.player = player;
        this.c = controllers;
        this.state = state;
        this.camera = camera;
        this.stats = stats;
        this.waterEffects = waterEffects;
        this.bodyAnimation = bodyAnimation;
    }

    void update() {
        updateDamageFeedback();
        if (c.health.isDead()) {
            player.getRiding().escape(player); // nothing holds the dead
            c.deathHandler.processDeathIfNeeded();
            return;
        }

        float dt = Game.getDeltaTime();

        // Don't fall through terrain that hasn't streamed in yet (async client render world). If
        // the chunk under us isn't rendered — an empty placeholder, or not arrived — hold
        // position instead of dropping into the void. Flight/spectator move freely (no fall), and
        // whoever is carried has no fall to stop.
        if (!c.flight.isFlying() && !c.spectator.isActive() && !player.getRiding().isCaptive()
                && !isGroundChunkReady()) {
            state.getVelocity().set(0f, 0f, 0f);
            Vector3d hp = state.getPosition();
            camera.setPosition(hp.x, hp.y + com.stonebreak.player.PlayerCharacter.get().eyeHeight(), hp.z);
            return;
        }

        c.health.updateSpawnProtection(dt, state.isOnGround());
        // Carried: a vehicle has the body, sitting in it (and, rowing, the player moves the vehicle)
        // or hanging from its talons.
        boolean carried = player.getRiding().tick(player, dt);
        boolean seated = carried && !player.getRiding().isCaptive();
        if (!carried) {
            updateBodyPhysics(dt);
        } else {
            c.swimming.updateWaterState(); // carried out of a swim: the eyes are dry now
            Game.getSoundSystem().setEnvironmentGain(1.0f);
            Game.getSoundSystem().setEnvironmentLowPass(0f);
        }

        Vector3d p = state.getPosition();
        placeCamera(p, seated ? com.stonebreak.vehicles.PlayerRiding.EYE_DROP : 0f);

        c.berserkerAbilities.update(dt, player);
        c.rangerAbilities.update(dt, player);
        c.effects.tick(dt);
        c.arcanistAbilities.update(dt, player);
        c.illusionistAbilities.update(dt, player);
        c.rogueAbilities.update(dt, player);
        c.dodge.update(dt, player);
        c.stealth.update(dt, player);
        // Any health decrease (combat, fall, drowning) cancels stealth entry / breaks stealth.
        float currentHealth = c.health.getHealth();
        if (currentHealth < lastHealthForStealth - 0.001f) {
            c.stealth.onDamageTaken(player);
        }
        lastHealthForStealth = currentHealth;
        RageTier rageTier = c.berserkerAbilities.getRage().getTier();
        c.attack.setAnimationSpeedMultiplier(rageTier.atLeast(RageTier.T2)
            ? 1f + RAGE_T2_ATTACK_SPEED_BONUS
            : 1f);
        c.attack.update(dt);
        c.bow.update(dt);
        c.stamina.update(dt);
        c.mana.update(dt);
        c.blockBreaker.update();
        if (player.getActiveBobber() != null) {
            stats.addTimeFishing(dt);
        }

        // Turn and pose the body (#457): the player graph, fed the flags this player replicates, so a remote copy
        // of it poses the same. Footsteps come from the pose (notifies, else the gait phase), before audio.
        // Asleep (the server said so): the body lies in its bed, turned to the bed's facing like a seat pins it.
        com.stonebreak.player.sleep.Sleepers.Bed bed = player.sleepTick(com.stonebreak.player.sleep.Sleepers.of(
                com.stonebreak.network.MultiplayerSession.localPlayerId()));
        boolean sleeping = bed != null;
        player.nightRestTick(dt);
        bodyAnimation.orient(dt, state.getVelocity(), camera.getFront(), carried || sleeping,
                sleeping ? bed.yaw() : carried ? player.getRiding().seatYaw() : 0f);
        bodyAnimation.setGesture(player.gesture());
        bodyAnimation.animate(dt, player.stateFlags(), player.getHorizontalSpeed(), seated, sleeping,
                player.getThirdPersonHeadYaw(), player.getThirdPersonHeadPitch(),
                com.stonebreak.items.held.HeldKind.of(player.getHeldItem()).graphValue(),
                player.isDrawingBow() ? player.getBowDrawProgress() : 0f, bodyEvents);
        player.updateGestureFx(dt);
        if (Game.getWorld() != null) {
            // Listener-relative audio (#445): AudioSpace moves the audio origin, hands the mixer small floats.
            com.stonebreak.audio.AudioSpace.setListener(Game.getSoundSystem(), p, camera.getFront(), camera.getUp());
        }

        c.fallDamage.update(c.flight.isFlying() || carried); // a fall starts where they are let go
        // Cactus contact: eighth heart every 0.5 s while a spiky cell touches the
        // body — same flight gate as fall damage, next to it in the sequence.
        c.cactusContact.update(dt, c.flight.isFlying());
        c.deathHandler.processDeathIfNeeded();
    }

    /** Water state and effects, gravity, integration with collision, ground check and damping. */
    private void updateBodyPhysics(float dt) {
        c.swimming.updateWaterState();
        boolean underwater = c.swimming.isInWater();
        Game.getSoundSystem().setEnvironmentGain(underwater ? PlayerConstants.UNDERWATER_AUDIO_DUCK_GAIN : 1.0f);
        Game.getSoundSystem().setEnvironmentLowPass(underwater ? PlayerConstants.UNDERWATER_AUDIO_LOWPASS_HZ : 0f);
        waterEffects.update(dt, state, c.swimming.isInWater());
        c.swimming.applyAntiFloatingPreIntegration(c.flight.isFlying(),
                c.jumpHandler.getLastNormalJumpTime(), c.jumpHandler.getNormalJumpGracePeriod());
        c.swimming.applyWaterFlow(c.flight.isFlying());

        c.movement.applyGravity();
        Vector3d posBeforeIntegrate = state.getPosition(); // live: reads the moved position after
        double prevX = posBeforeIntegrate.x;
        double prevZ = posBeforeIntegrate.z;
        boolean wasOnGround = state.isOnGround();
        boolean wasSprinting = c.stamina.isSprinting();
        c.movement.integrateAndCollide();
        recordDistance(dt, (float) (posBeforeIntegrate.x - prevX), (float) (posBeforeIntegrate.z - prevZ),
                wasOnGround, wasSprinting);
        if (c.spectator.isActive()) {
            state.setOnGround(false);
        }
        c.movement.applyDamping();
    }

    /** Accumulates horizontal travel (walked / sprinted / airborne) and airtime into the statistics. */
    private void recordDistance(float dt, float dx, float dz, boolean wasOnGround, boolean wasSprinting) {
        float horizDist = (float) Math.sqrt(dx * dx + dz * dz);
        if (horizDist > 0f) {
            stats.addTotalDistance(horizDist);
            if (wasOnGround && wasSprinting) {
                stats.addDistanceSprinted(horizDist);
            } else if (wasOnGround) {
                stats.addDistanceWalked(horizDist);
            } else {
                stats.addDistanceInAir(horizDist);
            }
        }
        if (!wasOnGround) {
            stats.addTimeInAir(dt);
        }
    }

    /**
     * Hurt flash, low-health pulse and camera jolt. Runs before the death / unloaded-ground early
     * returns, so a lethal hit still flashes and the jolt settles behind the death screen.
     */
    private void updateDamageFeedback() {
        var settings = com.stonebreak.config.Settings.getInstance();
        boolean motion = settings == null || !settings.isReducedMotion();
        c.damageFeedback.update(Game.getDeltaTime(), c.health.getHealth(), c.health.getMaxHealth(),
                c.health.isDead(), motion);
        camera.setViewShake(c.damageFeedback.shakeYaw(), c.damageFeedback.shakePitch(),
                c.damageFeedback.shakeRoll());
    }

    /** Eye-height camera in first person; terrain-clamped orbit camera in third person. */
    private void placeCamera(Vector3d feet, float eyeDrop) {
        Vector3d p = new Vector3d(feet.x, feet.y - eyeDrop, feet.z);
        if (player.getPerspective() == Player.Perspective.THIRD_PERSON) {
            // Pull camera back behind and slightly above the player, but stop short of
            // any solid terrain in the way so it never clips through walls/cliffs.
            Vector3d pivot = new Vector3d(p.x, p.y + com.stonebreak.player.PlayerCharacter.get().eyeHeight(), p.z);
            Vector3f offset = new Vector3f(camera.getFront()).mul(-4.0f).add(0f, 0.5f, 0f);
            float desired = offset.length();
            Vector3f dir = offset.normalize(new Vector3f());
            float hit = c.raycastEngine.distanceToFirstSolid(pivot, dir, desired);
            float dist = (hit == Float.MAX_VALUE) ? desired : Math.max(0.5f, hit - 0.3f);
            camera.setPosition(
                    pivot.x + dir.x * dist,
                    pivot.y + dir.y * dist,
                    pivot.z + dir.z * dist);
        } else {
            camera.setPosition(p.x, p.y + com.stonebreak.player.PlayerCharacter.get().eyeHeight(), p.z);
        }
    }

    /**
     * True when the chunk under the player is resident AND rendered (filled with streamed data
     * + meshed). On the client render world an unfilled placeholder reports false, so physics
     * holds the player until real terrain arrives rather than dropping them through it.
     */
    private boolean isGroundChunkReady() {
        World w = Game.getWorld();
        if (w == null) {
            return false;
        }
        Vector3d p = state.getPosition();
        return w.isAreaReadyAt((long) Math.floor(p.x), (long) Math.floor(p.y), (long) Math.floor(p.z));
    }
}
