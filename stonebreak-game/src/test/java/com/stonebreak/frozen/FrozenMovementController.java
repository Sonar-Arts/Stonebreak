package com.stonebreak.frozen;

import com.stonebreak.core.Game;
import com.stonebreak.frozen.FrozenCamera;
import com.stonebreak.frozen.FrozenFlightController;
import com.stonebreak.frozen.FrozenJumpHandler;
import com.stonebreak.frozen.FrozenSpectatorController;
import com.stonebreak.frozen.FrozenSwimmingController;
import com.stonebreak.frozen.FrozenPhysicsState;
import org.joml.Vector3d;
import org.joml.Vector3f;

import static com.stonebreak.frozen.FrozenPlayerConstants.CURRENT_RESISTANCE_THRESHOLD;
import static com.stonebreak.frozen.FrozenPlayerConstants.FLY_SPEED;
import static com.stonebreak.frozen.FrozenPlayerConstants.GRAVITY;
import static com.stonebreak.frozen.FrozenPlayerConstants.MIN_SWIM_CONTROL_AUTHORITY;
import static com.stonebreak.frozen.FrozenPlayerConstants.MOVE_SPEED;
import static com.stonebreak.frozen.FrozenPlayerConstants.NORMAL_JUMP_GRACE_PERIOD;
import static com.stonebreak.frozen.FrozenPlayerConstants.SPRINT_MULTIPLIER;
import static com.stonebreak.frozen.FrozenPlayerConstants.SWIM_SPEED;
import static com.stonebreak.frozen.FrozenPlayerConstants.WATER_GRAVITY;
import static com.stonebreak.frozen.FrozenPlayerConstants.WATER_HORIZONTAL_DRAG;
import static com.stonebreak.frozen.FrozenPlayerConstants.WATER_VERTICAL_DRAG;

/**
 * Integrates player velocity into position with collision resolution (one swept move through the
 * engine physics, which also keeps the ground flag), applies gravity
 * (context-sensitive based on swimming/flight/water-exit), applies friction and air/
 * water dampening, and processes WASD + jump input into horizontal velocity.
 */
public class FrozenMovementController {

    private final FrozenPhysicsState state;
    private final FrozenCamera camera;
    private final FrozenCollisionHandler collisionHandler;
    private final FrozenFlightController flight;
    private final FrozenSwimmingController swimming;
    private final FrozenJumpHandler jumpHandler;
    private final FrozenSpectatorController spectator;

    public FrozenMovementController(FrozenPhysicsState state, FrozenCamera camera, FrozenCollisionHandler collisionHandler,
                              FrozenFlightController flight, FrozenSwimmingController swimming, FrozenJumpHandler jumpHandler,
                              FrozenSpectatorController spectator) {
        this.state = state;
        this.camera = camera;
        this.collisionHandler = collisionHandler;
        this.flight = flight;
        this.swimming = swimming;
        this.jumpHandler = jumpHandler;
        this.spectator = spectator;
    }

    public void applyGravity() {
        if (state.isOnGround() || flight.isFlying()) return;
        Vector3f velocity = state.getVelocity();
        float dt = Game.getDeltaTime();
        float submersionFraction = swimming.getSubmersionFraction();
        if (submersionFraction > 0.0f) {
            // Blend smoothly from full air gravity to full water gravity across the surface
            // boundary (both endpoints match the old binary switch's values exactly), instead
            // of snapping instantly at the block boundary.
            float effectiveGravity = GRAVITY + (WATER_GRAVITY - GRAVITY) * submersionFraction;
            velocity.y -= effectiveGravity * dt;
        } else if (swimming.isInWaterExitAntiFloatPeriod()) {
            velocity.y -= GRAVITY * 2.0f * dt;
            if (velocity.y > 0.1f) velocity.y = 0.0f;
        } else {
            velocity.y -= GRAVITY * dt;
        }
    }

    public void integrateAndCollide() {
        Vector3d position = state.getPosition();
        Vector3f velocity = state.getVelocity();
        float dt = Game.getDeltaTime();

        if (spectator.isActive()) {
            position.x += velocity.x * dt;
            position.y += velocity.y * dt;
            position.z += velocity.z * dt;
            return;
        }

        collisionHandler.move(dt);
    }

    public void applyDamping() {
        Vector3f velocity = state.getVelocity();
        float dt = Game.getDeltaTime();

        if (flight.isFlying()) {
            float damping = 8.0f;
            float factor = (float) Math.exp(-damping * dt);
            velocity.x *= factor;
            velocity.y *= factor;
            velocity.z *= factor;
            return;
        }

        float friction;
        if (state.isPhysicallyInWater()) {
            friction = WATER_HORIZONTAL_DRAG;
        } else if (state.isOnGround()) {
            friction = 5.0f;
        } else {
            friction = 2.5f;
        }
        float frictionFactor = (float) Math.exp(-friction * dt);
        velocity.x *= frictionFactor;
        velocity.z *= frictionFactor;

        if (state.isPhysicallyInWater()) {
            float waterFactor = (float) Math.exp(-WATER_VERTICAL_DRAG * dt);
            velocity.y *= waterFactor;
        } else if (velocity.y > 0) {
            float airDamping = 0.1f;
            float airFactor = (float) Math.exp(-airDamping * dt);
            velocity.y *= airFactor;
        }
    }

    /**
     * Processes WASD + jump + sprint into velocity. Jump handling splits across
     * {@link FrozenFlightController} (toggle) and {@link FrozenJumpHandler} (ground/water jump).
     * {@code speedMultiplier} scales the computed move speed (1.0 = no modifier);
     * class ability buffs (e.g. the Ranger's Marked Prey chase) feed in through it.
     */
    public void processMovement(boolean forward, boolean backward, boolean left, boolean right,
                                boolean jump, boolean shift, boolean crouch, boolean sprinting, float speedMultiplier) {
        Vector3f velocity = state.getVelocity();
        Vector3f front = camera.getFront();
        Vector3f rightVec = camera.getRight();
        Vector3f frontDirection = new Vector3f(front.x, 0, front.z).normalize();
        Vector3f rightDirection = new Vector3f(rightVec.x, 0, rightVec.z).normalize();

        float speed;
        if (flight.isFlying()) {
            speed = shift ? FLY_SPEED * 2.0f : FLY_SPEED;
        } else if (state.isPhysicallyInWater()) {
            speed = sprinting ? SWIM_SPEED * SPRINT_MULTIPLIER : SWIM_SPEED;
        } else if (state.isOnGround()) {
            speed = sprinting ? MOVE_SPEED * SPRINT_MULTIPLIER : MOVE_SPEED;
        } else {
            speed = sprinting ? MOVE_SPEED * SPRINT_MULTIPLIER : MOVE_SPEED * 0.85f;
        }
        speed *= speedMultiplier;

        if (state.isPhysicallyInWater() && !flight.isFlying()) {
            float flowStrength = swimming.getCurrentFlowStrength();
            float controlAuthority = Math.max(MIN_SWIM_CONTROL_AUTHORITY,
                    1.0f - Math.min(1.0f, flowStrength / CURRENT_RESISTANCE_THRESHOLD));
            speed *= controlAuthority;
        }

        float dt = Game.getDeltaTime();
        if (forward) {
            velocity.x += frontDirection.x * speed * dt;
            velocity.z += frontDirection.z * speed * dt;
        }
        if (backward) {
            velocity.x -= frontDirection.x * speed * dt;
            velocity.z -= frontDirection.z * speed * dt;
        }
        if (right) {
            velocity.x += rightDirection.x * speed * dt;
            velocity.z += rightDirection.z * speed * dt;
        }
        if (left) {
            velocity.x -= rightDirection.x * speed * dt;
            velocity.z -= rightDirection.z * speed * dt;
        }

        boolean jumpPressed = jump && !jumpHandler.wasJumpPressed();
        boolean flightToggled = jumpPressed && !spectator.isActive() && flight.handleJumpPressForToggle();
        jumpHandler.processJumpInput(jump, flightToggled, flight.isFlying());
        swimming.applyVerticalSwimControl(jump, crouch, flight.isFlying());

        // In-input anti-floating safety (mirror of the original Player.processMovement tail).
        float currentTime = Game.getInstance().getTotalTimeElapsed();
        boolean withinGrace = (currentTime - jumpHandler.getLastNormalJumpTime()) < NORMAL_JUMP_GRACE_PERIOD;
        boolean antiFloatPeriod = swimming.isInWaterExitAntiFloatPeriod();
        if (!flight.isFlying() && !state.isPhysicallyInWater() && !state.isOnGround() &&
                velocity.y > 0 && (!withinGrace || antiFloatPeriod)) {
            velocity.y *= antiFloatPeriod ? 0.5f : 0.75f;
            if (jump) velocity.y *= 0.8f;
            if (velocity.y > 1.0f) velocity.y = 1.0f;
        }
    }
}
