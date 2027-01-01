package com.stonebreak.frozen;

import com.stonebreak.core.Game;
import com.stonebreak.frozen.FrozenPhysicsState;

import static com.stonebreak.frozen.FrozenPlayerConstants.JUMP_FORCE;
import static com.stonebreak.frozen.FrozenPlayerConstants.NORMAL_JUMP_GRACE_PERIOD;
import static com.stonebreak.frozen.FrozenPlayerConstants.WATER_BUOYANCY;
import static com.stonebreak.frozen.FrozenPlayerConstants.WATER_JUMP_BOOST;

/**
 * Handles jump input: initial-press detection, grace-period tracking for anti-float
 * logic, ground jumps, water-entry boost, held-key swimming buoyancy, and jump-release
 * damping for water exits. Works in concert with {@link FrozenFlightController} (which gets
 * first-refusal on the press for flight toggling).
 */
public class FrozenJumpHandler {

    private final FrozenPhysicsState state;
    private boolean wasJumpPressed;
    private float lastNormalJumpTime;
    private boolean canDoubleJump;
    private boolean doubleJumpUsed;

    public FrozenJumpHandler(FrozenPhysicsState state) {
        this.state = state;
    }

    public void setCanDoubleJump(boolean canDoubleJump) {
        this.canDoubleJump = canDoubleJump;
    }

    /**
     * Process jump input for this frame. Called from movement processing after flight
     * toggle logic has had a chance to consume the press.
     *
     * @param jump whether jump key is currently held
     * @param flightConsumedToggle whether flight toggle fired this frame (skip normal jump)
     * @param flying whether player is currently flying
     */
    public void processJumpInput(boolean jump, boolean flightConsumedToggle, boolean flying) {
        boolean wasOnGround = state.isOnGround();

        if (wasOnGround) {
            doubleJumpUsed = false;
        }

        boolean jumpPressed = jump && !wasJumpPressed;

        if (jumpPressed && !flying && wasOnGround && !state.isPhysicallyInWater()) {
            state.getVelocity().y = JUMP_FORCE;
            state.setOnGround(false);
            lastNormalJumpTime = Game.getInstance().getTotalTimeElapsed();
        }

        if (jumpPressed && !flying && !wasOnGround && !state.isPhysicallyInWater()
                && canDoubleJump && !doubleJumpUsed) {
            state.getVelocity().y = JUMP_FORCE;
            doubleJumpUsed = true;
            lastNormalJumpTime = Game.getInstance().getTotalTimeElapsed();
            state.setPreviousY(state.getPosition().y);
        }

        if (jumpPressed && !flying && state.isPhysicallyInWater()) {
            state.getVelocity().y += WATER_JUMP_BOOST;
        }

        if (jump && !flying && state.isPhysicallyInWater()) {
            state.getVelocity().y += WATER_BUOYANCY * Game.getDeltaTime();
        }

        // Release-damping for floating out of water
        boolean jumpReleased = !jump && wasJumpPressed;
        if (jumpReleased && !flying && !wasOnGround && state.getVelocity().y > 0 &&
                (state.isPhysicallyInWater() || state.wasInWaterLastFrame())) {
            state.getVelocity().y *= 0.3f;
        }

        wasJumpPressed = jump;
    }

    public float getLastNormalJumpTime() { return lastNormalJumpTime; }
    public boolean wasJumpPressed() { return wasJumpPressed; }
    public float getNormalJumpGracePeriod() { return NORMAL_JUMP_GRACE_PERIOD; }

    public void reset() {
        wasJumpPressed = false;
        lastNormalJumpTime = 0.0f;
        doubleJumpUsed = false;
    }
}
