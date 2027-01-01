package com.stonebreak.world.lighting;

import com.stonebreak.abi.WorldAbi;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.BlockType;

/**
 * Whether a block stops the light of the sky (libstonebreak, {@code sbg_block_stops_sky}). What the asset marks see-through passes it, and so do
 * stalagmites, cacti and walls; the player's "Leaf Transparency" setting does not matter, because it must not light the world anew.
 */
public final class BlockOpacity {

    private BlockOpacity() {
    }

    public static boolean isOpaque(BlockType type) {
        return type != null && WorldAbi.sbg_block_stops_sky(GameContent.handle(), type.getId()) > 0;
    }
}
