package com.stonebreak.player.physics;

import com.stonebreak.abi.PlayerAbi;
import com.stonebreak.core.Game;
import com.stonebreak.player.Camera;
import com.stonebreak.player.locomotion.FlightController;
import com.stonebreak.player.locomotion.JumpHandler;
import com.stonebreak.player.locomotion.SpectatorController;
import com.stonebreak.player.locomotion.SwimmingController;
import com.stonebreak.player.state.PhysicsState;

/**
 * Moves the body: what the keys do to its speed ({@link #processMovement}), and what a frame does to it ({@link #moveBody}, or its parts one by
 * one). Both are libstonebreak's. The controllers of flying, swimming and jumping share the body, so what they remember counts here too.
 */
public class MovementController {

    private final PhysicsState state;
    private final Camera camera;
    private final CollisionHandler collisionHandler;

    public MovementController(PhysicsState state, Camera camera, CollisionHandler collisionHandler,
                              FlightController flight, SwimmingController swimming, JumpHandler jumpHandler,
                              SpectatorController spectator) {
        this.state = state;
        this.camera = camera;
        this.collisionHandler = collisionHandler;
    }

    /** All a frame does to the body once it is known what it is in ({@link SwimmingController#updateWaterState}). */
    public void moveBody() {
        step(PlayerAbi.SBG_STEP_ALL & ~PlayerAbi.SBG_STEP_WATER);
    }

    public void applyGravity() {
        step(PlayerAbi.SBG_STEP_GRAVITY);
    }

    public void integrateAndCollide() {
        step(PlayerAbi.SBG_STEP_MOVE);
    }

    public void applyDamping() {
        step(PlayerAbi.SBG_STEP_SLOW);
    }

    private void step(int parts) {
        collisionHandler.step(parts, Game.getDeltaTime(), Game.getInstance().getTotalTimeElapsed());
    }

    /**
     * Processes WASD + jump + sprint into velocity.
     * {@code speedMultiplier} scales the computed move speed (1.0 = no modifier);
     * class ability buffs (e.g. the Ranger's Marked Prey chase) feed in through it.
     */
    public void processMovement(boolean forward, boolean backward, boolean left, boolean right,
                                boolean jump, boolean shift, boolean crouch, boolean sprinting, float speedMultiplier) {
        int keys = Camera.keys(forward, backward, left, right) | (jump ? PlayerAbi.SBG_KEY_JUMP : 0) | (shift ? PlayerAbi.SBG_KEY_FAST : 0)
                | (crouch ? PlayerAbi.SBG_KEY_DOWN : 0) | (sprinting ? PlayerAbi.SBG_KEY_SPRINT : 0);
        PlayerAbi.sbg_player_press(state.push(), camera.handle(), keys, speedMultiplier, Game.getDeltaTime(),
                Game.getInstance().getTotalTimeElapsed());
        state.pull();
    }
}
