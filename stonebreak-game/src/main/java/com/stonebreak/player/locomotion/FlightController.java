package com.stonebreak.player.locomotion;

import com.stonebreak.abi.PlayerAbi;
import com.stonebreak.abi.PlayerAbi.sbg_player;
import com.stonebreak.core.Game;
import com.stonebreak.player.state.PhysicsState;

/**
 * Creative-style flight of the body: whether it may fly (a command says so), whether it does (the jump key twice in a short time begins and ends
 * it), and up and down in it. A flight that ends leaves no more speed than a walk has.
 */
public class FlightController {

    private final PhysicsState state;

    public FlightController(PhysicsState state) {
        this.state = state;
    }

    /** Call on each jump-key press to process double-tap toggle. Returns true if toggled. */
    public boolean handleJumpPressForToggle() {
        boolean toggled = PlayerAbi.sbg_player_tap(state.push(), Game.getInstance().getTotalTimeElapsed()) != 0;
        state.pull();
        return toggled;
    }

    public void processAscent(boolean shift) { climb(false, shift); }

    public void processDescent(boolean shift) { climb(true, shift); }

    private void climb(boolean down, boolean fast) {
        PlayerAbi.sbg_player_climb(state.push(), down ? 1 : 0, fast ? 1 : 0);
        state.pull();
    }

    public boolean isFlying() { return state.isFlying(); }
    public void setFlying(boolean flying) { sbg_player.set_flying(state.handle(), flying ? 1 : 0); }

    public boolean isFlightEnabled() { return sbg_player.get_can_fly(state.handle()) != 0; }

    public void setFlightEnabled(boolean enabled) {
        PlayerAbi.sbg_player_let_fly(state.push(), enabled ? 1 : 0);
        state.pull();
    }

    public void reset() { state.forget(PlayerAbi.SBG_FORGET_FLIGHT); }
}
