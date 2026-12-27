package com.stonebreak.blocks.farming;

import com.stonebreak.audio.BlockSounds;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.core.Game;
import com.stonebreak.fx.bindings.BlockFx;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.player.Player;
import com.stonebreak.world.World;

/**
 * Right-click with a hoe. Tilling is an intent sent to the authoritative server ({@code BlockToggleC2S}, the packet a
 * door uses), which checks the hoe and the soil itself and replicates the new block.
 */
public final class HoeInteraction {

    private HoeInteraction() {
    }

    /** Tills the block if the player holds a hoe and it can be tilled; false lets the click fall through. */
    public static boolean tryTill(Player player, int x, int y, int z) {
        World world = Game.getWorld();
        if (world == null || !Farmland.isHoe(player.getInventory().getSelectedHotbarSlot().getItem())
                || !Farmland.canTill(world, x, y, z)) {
            return false;
        }
        if (!MultiplayerSession.sendBlockToggle(x, y, z)) {
            Farmland.till(world, x, y, z); // no live connection (bare/test world)
        }
        BlockSounds.playBreak(BlockType.TILLED_DIRT, x, y, z);
        BlockFx.hitAt(BlockType.TILLED_DIRT, x, y, z);
        return true;
    }
}
