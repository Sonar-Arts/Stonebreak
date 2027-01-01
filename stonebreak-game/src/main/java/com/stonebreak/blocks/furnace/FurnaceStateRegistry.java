package com.stonebreak.blocks.furnace;

import com.stonebreak.abi.ContainersAbi;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.container.Containers;
import com.stonebreak.blocks.container.Holders;
import com.stonebreak.util.BlockPos;
import com.stonebreak.world.World;

import java.util.Set;

/** The furnaces of a world ({@link Containers}). The server's smelt with its ticks; a client's show what the server said. */
public class FurnaceStateRegistry {

    private static final int KIND = ContainersAbi.SBG_FURNACE;

    private final Containers containers;
    private final Holders<FurnaceState> holders;

    public FurnaceStateRegistry(Containers containers) {
        this.containers = containers;
        this.holders = containers.holders(KIND, FurnaceState::new);
    }

    /**
     * Hears of a furnace whose contents or lit state changed, at once, and of its progress a few times a second; the server tells its clients then.
     */
    public void setStateChangeListener(Containers.StateListener listener) {
        containers.listen(KIND, listener);
    }

    /** Client: what the server says of the furnace ({@link FurnaceState#applyStateString}). */
    public void applyAuthoritativeState(BlockPos pos, String stateString, int ack) {
        containers.echo(KIND, pos, stateString, ack);
    }

    /** Writes the furnace into its world now and not with the next tick: somebody changed what is in it. */
    public void persist(World world, BlockPos pos) {
        containers.persist(KIND, pos);
    }

    /** The furnace at {@code pos}, or null. */
    public FurnaceState get(BlockPos pos) {
        return holders.get(pos);
    }

    /** Where there are furnaces now. */
    public Set<BlockPos> positions() {
        return holders.all().keySet();
    }

    /** The furnace at {@code pos}, an empty one if there was none. */
    public FurnaceState getOrCreate(BlockPos pos) {
        return holders.getOrCreate(pos);
    }

    public void onBlockPlaced(World world, int x, int y, int z, BlockType type) {
        if (type == BlockType.FURNACE) containers.placed(KIND, x, y, z);
    }

    /** The furnace is gone: what is in it drops. */
    public void onBlockBroken(World world, int x, int y, int z) {
        containers.broken(KIND, x, y, z, null);
    }
}
