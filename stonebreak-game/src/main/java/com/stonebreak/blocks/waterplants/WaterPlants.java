package com.stonebreak.blocks.waterplants;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.util.DropUtil;
import com.stonebreak.world.ServerMutationSinks;
import com.stonebreak.world.World;
import com.stonebreak.world.growth.SaplingGrowthSystem;
import org.joml.Vector3d;

/**
 * Where seaweed and kelp ({@link BlockType#growsInWater()}) grow and when they come loose. One block is one cell of the
 * plant: which piece it draws (sprout, stem or tip) follows from its own kind above and below it, by the SBO's
 * {@code multipart} table. Its cell stays full of water ({@link BlockType#holdsWater()}), so it needs still water to go
 * into and water over it: the surface is drawn by the water above. Worldgen plants both by the same rules, but on soft
 * floors only, never on stone ({@code native/src/features.cpp}, {@code seaweedAt} and {@code kelpAt}). Kelp also grows
 * taller by itself ({@link com.stonebreak.world.growth.KelpGrowthSystem}).
 */
public final class WaterPlants {

    private WaterPlants() {
    }

    /** What {@code plant} holds on to: the soft floor of any water, stone, or more of itself. */
    public static boolean canRootOn(BlockType plant, BlockType below) {
        return below == plant || isFloor(below);
    }

    private static boolean isFloor(BlockType block) {
        return block == BlockType.SAND || block == BlockType.RED_SAND || block == BlockType.GRAVEL
                || block == BlockType.CLAY || block == BlockType.STONE || SaplingGrowthSystem.isSoil(block);
    }

    /** Whether {@code plant} can go in this cell: a full water cell on a floor it can root in, under more water. */
    public static boolean canPlantAt(World world, BlockType plant, long x, long y, long z) {
        return world.getBlockAt(x, y, z) == BlockType.WATER && world.isWaterSourceAt(x, y, z)
                && canRootOn(plant, world.getBlockAt(x, y - 1, z))
                && world.getBlockAt(x, y + 1, z).holdsWater();
    }

    /**
     * Lets go of the plant that the block now at {@code (x, y, z)} no longer holds up (above it) or covers with
     * water (below it). Each piece drops itself and leaves its water; the pieces over it follow, because its own change
     * comes back through {@link World#setBlockAt}. Authoritative worlds only.
     */
    public static void popLoose(World world, long x, long y, long z) {
        BlockType now = world.getBlockAt(x, y, z);
        if (!isFloor(now)) {
            BlockType above = world.getBlockAt(x, y + 1, z);
            if (above.growsInWater() && above != now) {
                pop(world, above, x, y + 1, z);
            }
        }
        if (!now.holdsWater()) {
            BlockType below = world.getBlockAt(x, y - 1, z);
            if (below.growsInWater()) {
                pop(world, below, x, y - 1, z);
            }
        }
    }

    private static void pop(World world, BlockType plant, long x, long y, long z) {
        DropUtil.handleBlockBroken(world, new Vector3d(x + 0.5, y + 0.5, z + 0.5), plant);
        world.setBlockAt(x, y, z, BlockType.WATER, false);
        ServerMutationSinks.BlockSink sink = world.serverSinks().blocks();
        if (sink != null) {
            sink.onServerBlockChange(Math.toIntExact(x), Math.toIntExact(y), Math.toIntExact(z), BlockType.WATER);
        }
    }
}
