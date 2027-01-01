package com.stonebreak.frozen;

import com.stonebreak.player.combat.HealthController;
import com.stonebreak.frozen.FrozenPhysicsState;

import static com.stonebreak.frozen.FrozenPlayerConstants.HEALTH_PER_HEART;

/**
 * Tracks the player's descent arc and applies damage on landing. No damage for falls
 * of 4 blocks or less; 1/4 heart per additional block. No damage at all when landing
 * in water. Respects spawn protection.
 */
public class FrozenFallDamageHandler {

    private final FrozenPhysicsState state;
    private final HealthController health;

    public FrozenFallDamageHandler(FrozenPhysicsState state, HealthController health) {
        this.state = state;
        this.health = health;
    }

    public void update(boolean flying) {
        if (health.hasSpawnProtection()) {
            state.setPreviousY(state.getPosition().y);
            state.setWasFalling(false);
            return;
        }

        if (flying) {
            // Being in flight (including re-catching yourself mid-air after a toggle-off)
            // voids any fall in progress. Without this, wasFalling stays set and previousY
            // stays frozen at the pre-flight height, so the next landing takes damage for
            // a fall that never happened.
            state.setWasFalling(false);
        }

        if (!state.isOnGround() && state.getVelocity().y < 0 && !flying) {
            state.setWasFalling(true);
        }

        if (state.isOnGround() && state.wasFalling()) {
            float fallDistance = (float) (state.getPreviousY() - state.getPosition().y);
            if (fallDistance > 4.0f && !state.isPhysicallyInWater()) {
                float damage = (fallDistance - 4.0f) * (HEALTH_PER_HEART * 0.25f);
                // In a session the server lands the fall from the reported positions (#343).
                if (!com.stonebreak.network.MultiplayerSession.serverOwnsPlayerHealth()) {
                    health.damage(damage);
                }
            }
            state.setWasFalling(false);
        }

        if (state.isOnGround() || !state.wasFalling()) {
            state.setPreviousY(state.getPosition().y);
        }
    }
}
