package com.stonebreak.world.generation.trees;

import com.stonebreak.blocks.BlockType;

/**
 * Where a tree shape writes its blocks. Sapling growth writes into the world; tests supply an
 * in-memory grid so generated shapes can be checked against invariants such as leaf-decay reach.
 */
@FunctionalInterface
public interface TreeBlockSink {

    void placeBlock(int worldX, int worldY, int worldZ, BlockType blockType);
}
