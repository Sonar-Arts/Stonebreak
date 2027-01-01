package com.stonebreak.world.generation;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.GenerationAbi;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset;
import com.stonebreak.world.generation.abi.WorldgenAbi;
import com.stonebreak.world.generation.abi.WorldgenAbi.sbw_gen_config;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;

/** The blocks a world's generator is given to build with. */
public final class WorldgenBlocks {

    private WorldgenBlocks() {
    }

    public static List<BlockType> all() {
        NativeCubeGenerator.isAvailable(); // connects the two libraries
        try (Arena a = Arena.ofConfined()) {
            MemorySegment world = NativeTerrain.describe(a, 1L, TerrainGeneratorType.STANDARD, TerrainScalePreset.ONE_TO_FOUR, ClimateLayout.DEFAULT,
                HeightCurveVersion.CURRENT, WorldFeatureVersion.CURRENT, StandardShapeVersion.CURRENT, null);
            MemorySegment config = sbw_gen_config.allocate(a);
            GameLibrary.check(GenerationAbi.sbg_terrain_config(GameContent.handle(), world, config));
            List<BlockType> blocks = new ArrayList<>();
            for (int role = 0; role < WorldgenAbi.SBW_BLOCK_COUNT; role++) blocks.add(BlockType.getById(sbw_gen_config.get_block_ids(config, role)));
            return blocks;
        }
    }
}
