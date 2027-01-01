package com.stonebreak.player.locomotion;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.PlayerAbi;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.WorldCells;
import com.stonebreak.core.Game;
import com.stonebreak.player.PlayerCharacter;
import com.stonebreak.player.state.PhysicsState;
import com.stonebreak.world.World;

/**
 * The body in water. {@link #isInWater()} is about its eyes (overlays, sound), {@link PhysicsState#isPhysicallyInWater()} about any of it
 * (physics).
 */
public class SwimmingController {

    private final PhysicsState state;
    private World world;

    public SwimmingController(PhysicsState state, World world) {
        this.state = state;
        this.world = world;
    }

    public void setWorld(World world) {
        this.world = world;
    }

    /** Called once per frame at the start of update(), before physics integration. */
    public void updateWaterState() {
        state.step(world, PlayerAbi.SBG_STEP_WATER, Game.getDeltaTime(), 0f);
    }

    /** Eye-level water check — used by rendering overlays and public API. */
    public boolean isInWater() {
        float eyes = PlayerCharacter.get().eyeHeight();
        return WorldCells.of(world).lend(cells ->
                GameLibrary.check(PlayerAbi.sbg_player_eyes_wet(state.push(), GameContent.handle(), cells, eyes))) != 0;
    }

    public void reset() { state.forget(PlayerAbi.SBG_FORGET_WATER); }
}
