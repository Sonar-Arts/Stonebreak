package com.stonebreak.blocks.campfire;

import com.stonebreak.abi.ContainersAbi;
import com.stonebreak.blocks.container.Containers;
import com.stonebreak.blocks.container.Holders;
import com.stonebreak.crafting.SmeltingManager;
import com.stonebreak.items.Item;
import com.stonebreak.util.BlockPos;
import com.stonebreak.world.World;

/**
 * The campfires of the server's world ({@link Containers}), and the goblin camps they anchor. A client draws a fire from its block and state and has
 * none here.
 */
public class CampfireRegistry {

    private static final int KIND = ContainersAbi.SBG_CAMPFIRE;

    private final Containers containers;
    private final SmeltingManager smelting;
    private final Holders<CampfireState> holders;

    public CampfireRegistry(Containers containers, SmeltingManager smelting) {
        this.containers = containers;
        this.smelting = smelting;
        this.holders = containers.holders(KIND, CampfireState::new);
    }

    /** Hears of every fire whose state changed when it was written; the server tells its clients then. */
    public void setStateChangeListener(Containers.StateListener listener) {
        containers.listen(KIND, listener);
    }

    public void setAnchor(CampAnchor anchor) {
        containers.setAnchor(anchor);
    }

    public CampfireState get(BlockPos pos) {
        return holders.get(pos);
    }

    /** Whether {@code item} would cook on a fire. */
    public boolean isCookable(Item item) {
        return CampfireState.isCookable(smelting, item);
    }

    /** Puts one {@code item} on the fire at {@code pos}; false when it is not a fire, full, or uncookable. */
    public boolean cook(World world, BlockPos pos, Item item) {
        return item != null && containers.cook(pos, item.getId());
    }

    public void onBlockPlaced(World world, int x, int y, int z) {
        containers.placed(KIND, x, y, z);
    }

    /** The fire went out, broken or replaced. Spills what was cooking; any camp there disbands. */
    public void onBlockBroken(World world, int x, int y, int z) {
        containers.broken(KIND, x, y, z, null);
    }
}
