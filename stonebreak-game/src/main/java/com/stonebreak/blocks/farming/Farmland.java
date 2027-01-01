package com.stonebreak.blocks.farming;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.WorldAbi;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemType;
import com.stonebreak.world.World;

/**
 * Tilled dirt and what grows on it: a hoe turns soil under open air into {@code TILLED_DIRT}, wheat is planted on that and nowhere else. Wheat comes
 * loose with the soil under it, and tilled dirt under a solid block is plain dirt again; the world sees to both (libstonebreak, {@code farmland}).
 */
public final class Farmland {

    private Farmland() {
    }

    public static boolean isHoe(Item item) {
        return item != null && (item == ItemType.WOODEN_HOE || item == ItemType.STONE_HOE);
    }

    /** Whether a hoe works on this cell: soil under open air. */
    public static boolean canTill(World world, long x, long y, long z) {
        return !world.isClosed() && GameLibrary.check(WorldAbi.sbg_world_can_till(world.handle(), x, y, z)) != 0;
    }

    /** Tills the cell on an authoritative world; false when a hoe cannot. */
    public static boolean till(World world, long x, long y, long z) {
        return world.till(x, y, z);
    }

    /** Whether wheat can be planted in this cell. The client's placer and the server both ask. */
    public static boolean canPlantAt(World world, long x, long y, long z) {
        return !world.isClosed() && GameLibrary.check(WorldAbi.sbg_world_can_sow(world.handle(), x, y, z)) != 0;
    }
}
