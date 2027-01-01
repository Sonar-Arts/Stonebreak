package com.stonebreak.frozen;

import com.openmason.engine.voxel.world.LodPolicy;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.world.voxel.StonebreakBlockTable;

/** The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit. */
public final class FrozenOctreeLod {

    public static final int MAX_LEVEL = 8;
    private static final long CONTENT_RULES = 1;
    private static final int INCOMPLETE_DEPTH = 3;

    private FrozenOctreeLod() {
    }

    public static long contentVersion() {
        long h = CONTENT_RULES * 0x9E3779B97F4A7C15L;
        for (BlockType t : BlockType.values()) {
            h = h * 31 + t.name().hashCode();
            h = h * 31 + t.getId();
        }
        for (short f : StonebreakBlockTable.flags()) {
            h = h * 31 + f;
        }
        return h & Long.MAX_VALUE;
    }

    public static LodPolicy policy(int blocksPerCell, int radiusBlocks, int renderRadiusBlocks) {
        int k = Math.max(46, blocksPerCell);
        int maxLevel = 0;
        while (maxLevel < MAX_LEVEL && (long) (1 << (maxLevel + 1)) * k <= radiusBlocks) {
            maxLevel++;
        }
        int standby = Math.max(0, renderRadiusBlocks - 64);
        return new LodPolicy(k, maxLevel, radiusBlocks, INCOMPLETE_DEPTH, standby);
    }
}
