package com.stonebreak.blocks.container;

import com.stonebreak.util.BlockPos;
import com.stonebreak.world.World;
import org.joml.Vector3dc;

import java.lang.foreign.MemorySegment;
import java.util.Collection;
import java.util.function.BiFunction;

/**
 * The grids of one kind in a world ({@link Containers}). The server's world has the real ones and writes every change into its block states; a
 * client's are what the server said, and its player's clicks that are on their way.
 */
public class SlotGridRegistry<S extends SlotGridState> {

    protected final Containers containers;
    private final int kind;
    private final Holders<S> holders;

    protected SlotGridRegistry(Containers containers, int kind, BiFunction<BlockPos, MemorySegment, S> object) {
        this.containers = containers;
        this.kind = kind;
        this.holders = containers.holders(kind, object);
    }

    /** Hears of every grid whose state changed; the server tells its clients then. */
    public void setStateChangeListener(Containers.StateListener listener) {
        containers.listen(kind, listener);
    }

    /** The grid at {@code pos}, or null. */
    public S get(BlockPos pos) {
        return holders.get(pos);
    }

    /** All of them as of now, for whoever draws what they hold. */
    public Collection<S> all() {
        return holders.all().values();
    }

    /** The grid at {@code pos}, an empty one if there was none. */
    public S getOrCreate(BlockPos pos) {
        return holders.getOrCreate(pos);
    }

    /** Client: what the server says of the block ({@link BlockHolder#applyStateString}). */
    public void applyAuthoritativeState(BlockPos pos, String stateString, int ack) {
        containers.echo(kind, pos, stateString, ack);
    }

    /** Writes the grid into its world, after somebody changed what is in it, and tells the listener if it is another state. */
    public void persist(World world, BlockPos pos) {
        containers.persist(kind, pos);
    }

    /** The block was placed: an empty grid, also where a client still has one it was never told had broken. */
    public void onBlockPlaced(World world, int x, int y, int z) {
        containers.placed(kind, x, y, z);
    }

    /** The block is gone: everything in it drops, toward {@code breaker} if that is not null. */
    public void onBlockBroken(World world, int x, int y, int z, Vector3dc breaker) {
        containers.broken(kind, x, y, z, breaker);
    }
}
