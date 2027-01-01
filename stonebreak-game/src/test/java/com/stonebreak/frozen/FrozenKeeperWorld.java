package com.stonebreak.frozen;

import com.stonebreak.blocks.BlockType;
import org.joml.Vector3dc;

/** What the frozen furnaces, fires, chests and racks asked of their world, which was Java too. */
public interface FrozenKeeperWorld {

    boolean isLoaded(long x, long y, long z);

    BlockType getBlockAt(long x, long y, long z);

    String getBlockStateAt(long x, long y, long z);

    void setBlockStateAt(long x, long y, long z, String state);

    void setBlockAnimState(long x, long y, long z, String anim);

    boolean isAuthoritative();

    void scheduleChunkRemeshAt(long x, long y, long z);

    /** {@code DropUtil.createItemDrop}. */
    void drop(Vector3dc position, FrozenItemStack stack, Vector3dc preferencePoint);

    default void drop(Vector3dc position, FrozenItemStack stack) {
        drop(position, stack, null);
    }

    /** A cube of it. */
    interface Piece {
        FrozenKeeperWorld world();

        boolean contains(long x, long y, long z);

        void forEachState(Visitor visitor);

        void forEachRawState(Visitor visitor);
    }

    interface Visitor {
        void accept(long x, long y, long z, String state);
    }
}
