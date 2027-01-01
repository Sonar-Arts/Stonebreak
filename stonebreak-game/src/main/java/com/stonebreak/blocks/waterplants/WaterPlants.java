package com.stonebreak.blocks.waterplants;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.WorldAbi;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.world.World;

/**
 * Where seaweed and kelp ({@link BlockType#growsInWater()}) can be planted. One block is one cell of the plant: which piece it draws (sprout, stem or
 * tip) follows from its own kind above and below it, by the SBO's {@code multipart} table. Its cell stays full of water
 * ({@link BlockType#holdsWater()}). When they come loose, and how kelp grows, is the world's (libstonebreak, {@code plants}, {@code Kelp}).
 */
public final class WaterPlants {

    private WaterPlants() {
    }

    /** What {@code plant} holds on to: the soft floor of any water, stone, or more of itself. */
    public static boolean canRootOn(BlockType plant, BlockType below) {
        return GameLibrary.check(WorldAbi.sbg_block_roots_on(GameContent.handle(), plant.getId(), below.getId())) != 0;
    }

    /** Whether {@code plant} can go in this cell: a full water cell on a floor it can root in, under more water. */
    public static boolean canPlantAt(World world, BlockType plant, long x, long y, long z) {
        return !world.isClosed() && GameLibrary.check(WorldAbi.sbg_world_can_root(world.handle(), plant.getId(), x, y, z)) != 0;
    }
}
