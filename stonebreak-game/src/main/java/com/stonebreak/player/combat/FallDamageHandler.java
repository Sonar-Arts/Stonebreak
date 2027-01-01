package com.stonebreak.player.combat;

import com.stonebreak.abi.PlayerAbi;
import com.stonebreak.player.state.PhysicsState;

/**
 * Tracks the player's descent arc and applies damage on landing. No damage for falls
 * of 4 blocks or less; 1/4 heart per additional block. No damage at all when landing
 * in water. Respects spawn protection.
 */
public class FallDamageHandler {

    private final PhysicsState state;
    private final HealthController health;

    public FallDamageHandler(PhysicsState state, HealthController health) {
        this.state = state;
        this.health = health;
    }

    public void update(boolean flying) {
        float damage = PlayerAbi.sbg_player_land(state.push(), flying ? 1 : 0, health.hasSpawnProtection() ? 1 : 0);
        // In a session the server lands the fall from the reported positions (#343).
        if (damage > 0f && !com.stonebreak.network.MultiplayerSession.serverOwnsPlayerHealth()) {
            health.damage(damage);
        }
    }
}
