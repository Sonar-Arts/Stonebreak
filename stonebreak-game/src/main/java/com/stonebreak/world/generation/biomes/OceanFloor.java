package com.stonebreak.world.generation.biomes;

import com.stonebreak.blocks.BlockType;

// TODO(native-port): Move OceanFloorTest onto native surface samples, then delete.
/**
 * The {@link BiomeType#OCEAN} sea floor, shared by both generators: 97% sand, 2% dirt, 1% clay,
 * picked per column from a hash of the world seed and the column, so every column always gets
 * the same block whatever order chunks generate in.
 *
 * @deprecated Java mirror of the native surface rule in shape.cpp; no game code calls it (OceanFloorTest, DesertGravel,
 * LakeBed only). Part of the Java mirror of the native Standard generator (shapes 1-2; the Java height path is
 * deprecated since 2026-12-01, Cenda required since 2026-12-03).
 */
@Deprecated
public final class OceanFloor {

    private OceanFloor() {}

    /** The sea-floor block for one column. */
    public static BlockType block(int worldX, int worldZ, long seed) {
        long h = seed ^ 0x6F63_6561_6E66_6CL;            // "oceanfl"
        h = (h ^ (worldX * 0x9E37_79B9_7F4A_7C15L)) * 0xBF58_476D_1CE4_E5B9L;
        h = (h ^ (worldZ * 0xC2B2_AE3D_27D4_EB4FL)) * 0x94D0_49BB_1331_11EBL;
        h ^= h >>> 31;
        int r = (int) Long.remainderUnsigned(h, 100);
        return r < 97 ? BlockType.SAND : (r < 99 ? BlockType.DIRT : BlockType.CLAY);
    }
}
