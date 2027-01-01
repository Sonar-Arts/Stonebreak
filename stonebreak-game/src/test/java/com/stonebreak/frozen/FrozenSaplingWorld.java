package com.stonebreak.frozen;

import com.openmason.engine.voxel.world.CubePos;
import com.stonebreak.blocks.BlockType;

/**
 * The world as {@link FrozenSaplingGrowthSystem} sees it. Production is {@link FrozenWorldSaplingWorld};
 * tests supply an in-memory grid. Block coordinates are {@code long} (#447).
 */
public interface FrozenSaplingWorld {

    BlockType getBlock(long x, long y, long z);

    /** Writes a block through the world's block-change funnel (replicated to clients). */
    void setBlock(long x, long y, long z, BlockType type);

    /**
     * True when every cell of the box {@code [x - radius, x + radius] x [y, y + height] x
     * [z - radius, z + radius]} is known (resident cube or known air): a tree grown there decides on
     * complete information.
     */
    boolean isAreaLoaded(long x, long y, long z, int radius, int height);

    /**
     * The sapling progress persisted with a cube ({@link FrozenSaplingGrowthSystem#encodeSection}), or null.
     * Production keeps it in the cube's blob section {@link FrozenSaplingGrowthSystem#BLOB_SECTION}.
     */
    byte[] readSaplings(CubePos cube);

    /** Stores (non-null) or clears (null) a cube's sapling progress; no-op for an unloaded cube. */
    void writeSaplings(CubePos cube, byte[] section);

    /** Called once by the system it serves (adapters register world hooks here). */
    default void attach(FrozenSaplingGrowthSystem system) {
    }

    /** Called once by the bush or wheat system it serves (adapters register world hooks here). */
    default void attach(FrozenStagedPlantGrowth system) {
    }

    /** Called once by the kelp system it serves (adapters register world hooks here). */
    default void attach(FrozenKelpGrowthSystem system) {
    }

    /** True when the cell is full, still water (a source): what a water plant can grow into. */
    default boolean isStillWater(long x, long y, long z) {
        return getBlock(x, y, z) == BlockType.WATER;
    }

    /** The block-state string at a cell, or null. */
    default String getState(long x, long y, long z) {
        return null;
    }

    /** Writes a cell's block-state string (null clears it). */
    default void setState(long x, long y, long z, String state) {
    }

    /** A named blob section persisted with a cube, or null. */
    default byte[] readSection(CubePos cube, String section) {
        return null;
    }

    /** Stores (non-null) or clears (null) a named blob section of a cube; no-op for an unloaded cube. */
    default void writeSection(CubePos cube, String section, byte[] bytes) {
    }
}
