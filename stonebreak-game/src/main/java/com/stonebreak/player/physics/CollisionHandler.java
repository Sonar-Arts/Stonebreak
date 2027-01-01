package com.stonebreak.player.physics;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.PlayerAbi;
import com.stonebreak.player.state.PhysicsState;
import com.stonebreak.world.World;

/**
 * The player's body among the blocks ({@code SBG_STEP_MOVE}): one swept move per frame that slides along walls, climbs steps while standing
 * (anything up to half a block, snow layers up to a full one), gets onto ledges in a jump by the same limits, lands, and leaves the ground at an
 * edge. Door panels and scene colliders are walls.
 */
public class CollisionHandler {

    private final PhysicsState state;
    private World world;

    public CollisionHandler(PhysicsState state, World world) {
        this.state = state;
        this.world = world;
    }

    public void setWorld(World world) {
        this.world = world;
    }

    /** Moves the player by its velocity times {@code dt} through the world and updates the ground flag. */
    public void move(float dt) {
        step(PlayerAbi.SBG_STEP_MOVE, dt, 0f);
    }

    void step(int parts, float dt, float time) {
        state.step(world, parts, dt, time);
    }

    /** {@code PhysicsBody.CONTACT_*} of the last {@link #move}. */
    public int lastContacts() {
        return PlayerAbi.sbg_player.get_contacts(state.handle());
    }

    /**
     * Returns true if the player's box currently overlaps anything it collides with. Used to warn
     * the player that exiting spectator mode will leave them stuck.
     */
    public boolean isPlayerInsideSolidBlock() {
        return GameLibrary.check(PlayerAbi.sbg_player_stuck(state.push(), PhysicsState.physicsOf(world, true))) != 0;
    }
}
