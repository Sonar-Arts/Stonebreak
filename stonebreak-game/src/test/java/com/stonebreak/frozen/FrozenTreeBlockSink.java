package com.stonebreak.frozen;

import com.stonebreak.blocks.BlockType;

/** The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit. */
@FunctionalInterface
public interface FrozenTreeBlockSink {

    void placeBlock(int worldX, int worldY, int worldZ, BlockType blockType);
}
