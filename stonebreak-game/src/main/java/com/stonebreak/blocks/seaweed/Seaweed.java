package com.stonebreak.blocks.seaweed;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.util.DropUtil;
import com.stonebreak.world.ServerMutationSinks;
import com.stonebreak.world.World;
import com.stonebreak.world.growth.SaplingGrowthSystem;
import org.joml.Vector3d;

/**
 * Where seaweed grows and when it comes loose. One block is one cell of the plant: which piece it draws (stem or tip)
 * follows from the seaweed above and below it, by the SBO's {@code multipart} table. Its cell stays full of water
 * ({@link BlockType#holdsWater()}), so it needs still water to go into and water over it: the surface is drawn by the
 * water above. Worldgen plants it by the same rules, but on soft floors only, never on stone
 * ({@code native/src/features.cpp}, {@code seaweedAt}).
 */
public final class Seaweed {

    private Seaweed() {
    }

    /** What a plant holds on to: the soft floor of any water, stone, or more seaweed. */
    public static boolean canRootOn(BlockType below) {
        return below == BlockType.SEAWEED || below == BlockType.SAND || below == BlockType.RED_SAND
                || below == BlockType.GRAVEL || below == BlockType.CLAY || below == BlockType.STONE
                || SaplingGrowthSystem.isSoil(below);
    }

    /** Whether seaweed can be planted in this cell: a full water cell on a floor it can root in, under more water. */
    public static boolean canPlantAt(World world, long x, long y, long z) {
        return world.getBlockAt(x, y, z) == BlockType.WATER && world.isWaterSourceAt(x, y, z)
                && canRootOn(world.getBlockAt(x, y - 1, z))
                && world.getBlockAt(x, y + 1, z).holdsWater();
    }

    /**
     * Lets go of the seaweed that the block now at {@code (x, y, z)} no longer holds up (above it) or covers with
     * water (below it). Each piece drops itself and leaves its water; the pieces over it follow, because its own change
     * comes back through {@link World#setBlockAt}. Authoritative worlds only.
     */
    public static void popLoose(World world, long x, long y, long z) {
        BlockType now = world.getBlockAt(x, y, z);
        if (!canRootOn(now)) {
            pop(world, x, y + 1, z);
        }
        if (!now.holdsWater()) {
            pop(world, x, y - 1, z);
        }
    }

    private static void pop(World world, long x, long y, long z) {
        if (world.getBlockAt(x, y, z) != BlockType.SEAWEED) {
            return;
        }
        DropUtil.handleBlockBroken(world, new Vector3d(x + 0.5, y + 0.5, z + 0.5), BlockType.SEAWEED);
        world.setBlockAt(x, y, z, BlockType.WATER, false);
        ServerMutationSinks.BlockSink sink = world.serverSinks().blocks();
        if (sink != null) {
            sink.onServerBlockChange(Math.toIntExact(x), Math.toIntExact(y), Math.toIntExact(z), BlockType.WATER);
        }
    }
}
