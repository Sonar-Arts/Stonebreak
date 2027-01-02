package com.stonebreak.network.client.handlers;

import com.stonebreak.blocks.BlockMeta;
import com.stonebreak.blocks.container.ChestState;
import com.stonebreak.blocks.furnace.FurnaceState;
import com.stonebreak.blocks.meatrack.MeatRackState;
import com.stonebreak.core.Game;
import com.stonebreak.network.client.ClientCubeStreamer;
import com.stonebreak.network.packet.world.BlockChangeS2C;
import com.stonebreak.network.packet.world.BlockMetaS2C;
import com.stonebreak.network.packet.world.BlockStateS2C;
import com.stonebreak.network.packet.world.MultiBlockChangeS2C;
import com.stonebreak.util.BlockPos;
import com.stonebreak.world.World;

/**
 * Applies the server's block changes to the game's client world, without sending them back as edits. What they do, and that they wait for a cube
 * which is still on its way, is {@link ClientCubeStreamer}'s; here a furnace, chest or meat rack that is shown hears of its contents.
 */
public final class ClientBlockHandler {

    private final ClientCubeStreamer streamer;

    public ClientBlockHandler(ClientChunkHandler chunkHandler) {
        streamer = chunkHandler.streamer();
        streamer.setStateListener((x, y, z, state, ack) -> showContents(Game.getWorld(), x, y, z, state, ack));
    }

    public void applyBlockChange(BlockChangeS2C s) {
        streamer.applyBlockChange(Game.getWorld(), s);
    }

    public void applyMultiBlock(MultiBlockChangeS2C m) {
        streamer.applyMultiBlock(Game.getWorld(), m);
    }

    /** Snow layer counts or water flow levels (value 0 = entry removed). */
    public void applyBlockMeta(BlockMetaS2C m) {
        streamer.applyBlockMeta(Game.getWorld(), m);
    }

    /** A block's state: how it looks, what it holds (furnace contents and progress, a chest's slots, ...). */
    public void applyBlockState(BlockStateS2C s) {
        streamer.applyBlockState(Game.getWorld(), s);
    }

    /** Feeds the displayed containers in place, so that an open one tracks live. */
    public static void showContents(World world, long x, long y, long z, String state, int ack) {
        String payload = BlockMeta.payload(state);
        if (world == null || payload == null || x != (int) x || y != (int) y || z != (int) z) {
            return; // the container registries are int-keyed (BlockPos)
        }
        BlockPos pos = new BlockPos((int) x, (int) y, (int) z);
        if (world.getFurnaceRegistry() != null && payload.startsWith(FurnaceState.STATE_PREFIX)) {
            world.getFurnaceRegistry().applyAuthoritativeState(pos, payload, ack);
        }
        if (ChestState.isChestState(payload)) {
            world.getChestRegistry().applyAuthoritativeState(pos, payload, ack);
        }
        if (MeatRackState.isMeatRackState(payload)) {
            world.getMeatRackRegistry().applyAuthoritativeState(pos, payload, ack);
        }
    }
}
