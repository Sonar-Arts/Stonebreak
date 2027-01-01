package com.stonebreak.blocks.container;

import com.stonebreak.abi.ContainersAbi;
import com.stonebreak.util.BlockPos;
import com.stonebreak.world.World;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The world's chests; see {@link SlotGridRegistry}.
 *
 * <p>The lid is the chest's animation state ({@code World.setBlockAnimState}): in the server's world it is up while anyone looks into the chest, and every
 * client draws what the server set. A client's own screen also raises its lid at once ({@link #setLidOpen}), only for drawing, so that opening never
 * waits for the server.
 */
public class ChestRegistry extends SlotGridRegistry<ChestState> {

    /** SBO state names of {@code SB_Chest.sbo}. */
    public static final String LID_OPEN = "Open";
    public static final String LID_CLOSED = "Closed";

    /** Client: chests whose screen the local player has open. */
    private final Set<BlockPos> openLids = ConcurrentHashMap.newKeySet();

    ChestRegistry(Containers containers) {
        super(containers, ContainersAbi.SBG_CHEST, ChestState::new);
    }

    public void setLidOpen(BlockPos pos, boolean open) {
        if (pos == null) return;
        if (open) openLids.add(pos);
        else openLids.remove(pos);
    }

    public boolean isLidOpen(BlockPos pos) {
        return openLids.contains(pos);
    }

    /** Server: a player looks into the chest at {@code pos} or no longer does. The first one raises the lid, the last one to leave lowers it. */
    public void setViewing(World world, BlockPos pos, int playerId, boolean open) {
        if (pos == null) return;
        containers.call(() -> ContainersAbi.sbg_chest_view(containers.handle(), pos.x(), pos.y(), pos.z(), playerId, open ? 1 : 0));
    }

    /** Server: the player left and looks into no chest any more. */
    public void stopViewingAll(World world, int playerId) {
        containers.call(() -> ContainersAbi.sbg_chest_leave(containers.handle(), playerId));
    }

    /** Server: how many players have the chest at {@code pos} open. */
    public int viewerCount(BlockPos pos) {
        return containers.call(() -> ContainersAbi.sbg_chest_viewers(containers.handle(), pos.x(), pos.y(), pos.z()));
    }
}
