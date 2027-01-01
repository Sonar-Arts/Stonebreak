package com.stonebreak.frozen;

import com.stonebreak.player.combat.HealthController;
import static com.stonebreak.frozen.FrozenPlayerConstants.PLAYER_HEIGHT;
import static com.stonebreak.frozen.FrozenPlayerConstants.PLAYER_WIDTH;

import com.stonebreak.frozen.FrozenCactusContactRules;
import com.stonebreak.frozen.FrozenPhysicsState;
import com.stonebreak.world.World;

/**
 * Applies eighth-heart contact damage while the player's body touches a cactus:
 * one pulse ({@link FrozenCactusContactRules#DAMAGE_PER_PULSE}) every
 * {@link FrozenCactusContactRules#PULSE_INTERVAL} in contact. World-bound controller —
 * re-pointed at world change like {@code FrozenCollisionHandler}. The same gates
 * {@code FrozenFallDamageHandler} respect apply here: no damage while flying or under
 * spawn protection.
 *
 * <p>Timer pattern follows {@code FrozenFallDamageHandler}/{@code RuneZone}: the
 * check itself throttles the pulses (the player's only i-frames are dodge's), so the
 * contact probe re-tests the footprint cells each tick and the timer accumulates the
 * interval between them.
 */
public class FrozenCactusContactDamage {

    private final FrozenPhysicsState state;
    private final HealthController health;
    private World world;
    private float timer;

    public FrozenCactusContactDamage(World world, FrozenPhysicsState state, HealthController health) {
        this.world = world;
        this.state = state;
        this.health = health;
    }

    /** Re-points this controller at {@code world} (see {@code PlayerControllers.setWorld}). */
    public void setWorld(World world) {
        this.world = world;
    }

    public void update(float deltaTime, boolean flying) {
        if (world == null || flying || health.hasSpawnProtection()) {
            return;
        }
        if (!inContact()) {
            timer = 0f;
            return;
        }
        timer += deltaTime;
        if (timer < FrozenCactusContactRules.PULSE_INTERVAL) {
            return;
        }
        timer -= FrozenCactusContactRules.PULSE_INTERVAL; // keep remainders so pulses stay even
        // In a session the server tests the contact against its own world (#343).
        if (!com.stonebreak.network.MultiplayerSession.serverOwnsPlayerHealth()) {
            health.damage(FrozenCactusContactRules.DAMAGE_PER_PULSE);
        }
    }

    /**
     * True when any cactus cell touches the player's body: the standing footprint
     * cells expanded by the probe margin, so a body flush against the solid spiky
     * cell (or resting on its tip) reads as contact.
     */
    private boolean inContact() {
        var position = state.getPosition();
        float halfWidth = PLAYER_WIDTH / 2;
        return FrozenCactusContactRules.touchesCactus(world,
                position.x - halfWidth, position.y, position.z - halfWidth,
                position.x + halfWidth, position.y + PLAYER_HEIGHT, position.z + halfWidth);
    }
}
