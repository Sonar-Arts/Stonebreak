package com.stonebreak.player.locomotion;

import com.stonebreak.abi.PlayerAbi;
import com.stonebreak.player.combat.HealthController;
import com.stonebreak.player.state.PhysicsState;

/** Spectator mode of the body: it flies, through everything, and afterwards it may fly and does as it did before. */
public class SpectatorController {

    private final PhysicsState state;
    private final HealthController health;

    public SpectatorController(PhysicsState state, FlightController flight, HealthController health) {
        this.state = state;
        this.health = health;
    }

    public void setActive(boolean enable) {
        if (enable == isActive()) return;
        PlayerAbi.sbg_player_spectate(state.push(), enable ? 1 : 0);
        state.pull();
        // No fall damage while the player gets back into normal physics.
        if (!enable) health.enableSpawnProtection();
    }

    public boolean isActive() { return state.isSpectating(); }
}
