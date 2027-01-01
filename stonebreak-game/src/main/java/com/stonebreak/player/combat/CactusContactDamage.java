package com.stonebreak.player.combat;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.PlayerAbi;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.WorldCells;
import com.stonebreak.blocks.cactus.CactusContactRules;
import com.stonebreak.player.state.PhysicsState;
import com.stonebreak.world.World;

/**
 * Applies eighth-heart contact damage while the player's body touches a cactus:
 * one pulse ({@link CactusContactRules#DAMAGE_PER_PULSE}) every
 * {@link CactusContactRules#PULSE_INTERVAL} in contact. World-bound controller —
 * re-pointed at world change like {@code CollisionHandler}. The same gates
 * {@code FallDamageHandler} respect apply here: no damage while flying or under
 * spawn protection.
 */
public class CactusContactDamage {

    private final PhysicsState state;
    private final HealthController health;
    private World world;

    public CactusContactDamage(World world, PhysicsState state, HealthController health) {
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
        boolean stings = WorldCells.of(world).lend(cells ->
                GameLibrary.check(PlayerAbi.sbg_player_sting(state.push(), GameContent.handle(), cells, deltaTime))) != 0;
        // In a session the server tests the contact against its own world (#343).
        if (stings && !com.stonebreak.network.MultiplayerSession.serverOwnsPlayerHealth()) {
            health.damage(CactusContactRules.DAMAGE_PER_PULSE);
        }
    }
}
