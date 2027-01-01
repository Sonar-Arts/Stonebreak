package com.stonebreak.player.locomotion;

import com.stonebreak.abi.PlayerAbi;
import com.stonebreak.abi.PlayerAbi.sbg_player;
import com.stonebreak.core.Game;
import com.stonebreak.player.state.PhysicsState;

/** The jump key on the body: a jump from the ground, a second one in the air for who has learned it, strokes in water. */
public class JumpHandler {

    private final PhysicsState state;

    public JumpHandler(PhysicsState state) {
        this.state = state;
    }

    public void setCanDoubleJump(boolean canDoubleJump) {
        sbg_player.set_can_double_jump(state.handle(), canDoubleJump ? 1 : 0);
    }

    /**
     * The jump key for this frame, by itself ({@code MovementController.processMovement} has it with the others).
     *
     * @param jump whether jump key is currently held
     * @param flightConsumedToggle whether flight toggle fired this frame; it makes no difference, {@code flying} says what came of it
     * @param flying whether player is currently flying
     */
    public void processJumpInput(boolean jump, boolean flightConsumedToggle, boolean flying) {
        PlayerAbi.sbg_player_jump(state.push(), jump ? 1 : 0, flying ? 1 : 0, Game.getDeltaTime(), Game.getInstance().getTotalTimeElapsed());
        state.pull();
    }

    public void reset() { state.forget(PlayerAbi.SBG_FORGET_JUMP); }
}
