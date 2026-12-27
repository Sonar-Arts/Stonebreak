package com.stonebreak.blocks.farming;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemType;
import com.stonebreak.util.DropUtil;
import com.stonebreak.world.ServerMutationSinks;
import com.stonebreak.world.World;
import com.stonebreak.world.growth.SaplingGrowthSystem;
import org.joml.Vector3d;

/**
 * Tilled dirt and what grows on it. A hoe turns soil with nothing on top into {@link BlockType#TILLED_DIRT};
 * {@link ItemType#WHEAT_SEEDS} plant {@link BlockType#WHEAT_CROP} on that and nowhere else. Wheat comes loose with the
 * soil under it, and tilled dirt pressed under a solid block is plain dirt again.
 */
public final class Farmland {

    private Farmland() {
    }

    public static boolean isHoe(Item item) {
        return item != null && (item == ItemType.WOODEN_HOE || item == ItemType.STONE_HOE);
    }

    /** Whether a hoe works on this cell: soil under open air. */
    public static boolean canTill(World world, long x, long y, long z) {
        return SaplingGrowthSystem.isSoil(world.getBlockAt(x, y, z)) && world.getBlockAt(x, y + 1, z) == BlockType.AIR;
    }

    /** Tills the cell on an authoritative world; false when a hoe cannot. */
    public static boolean till(World world, long x, long y, long z) {
        if (!canTill(world, x, y, z)) {
            return false;
        }
        replace(world, x, y, z, BlockType.TILLED_DIRT);
        return true;
    }

    /** Whether wheat can be planted in this cell. The client's placer and the server both ask. */
    public static boolean canPlantAt(World world, long x, long y, long z) {
        return world.getBlockAt(x, y, z) == BlockType.AIR && world.getBlockAt(x, y - 1, z) == BlockType.TILLED_DIRT;
    }

    /** Settles the cells above and below one that just changed. Authoritative worlds only. */
    public static void onBlockChanged(World world, long x, long y, long z) {
        BlockType now = world.getBlockAt(x, y, z);
        if (now != BlockType.TILLED_DIRT && world.getBlockAt(x, y + 1, z) == BlockType.WHEAT_CROP) {
            DropUtil.handleBlockBroken(world, new Vector3d(x + 0.5, y + 1.5, z + 0.5), BlockType.WHEAT_CROP,
                    world.getBlockStateAt(x, y + 1, z), null, 0, null);
            replace(world, x, y + 1, z, BlockType.AIR);
        }
        if (now.isSolid() && world.getBlockAt(x, y - 1, z) == BlockType.TILLED_DIRT) {
            replace(world, x, y - 1, z, BlockType.DIRT);
        }
    }

    private static void replace(World world, long x, long y, long z, BlockType block) {
        world.setBlockAt(x, y, z, block);
        ServerMutationSinks.BlockSink sink = world.serverSinks().blocks();
        if (sink != null) {
            sink.onServerBlockChange(Math.toIntExact(x), Math.toIntExact(y), Math.toIntExact(z), block);
        }
    }
}
