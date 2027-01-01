package com.stonebreak.frozen;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.ItemType;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public final class FrozenBrokenDrops {

    public static BlockType getBlockDrop(BlockType brokenBlock) {
        if (brokenBlock == null) {
            return null;
        }
        
        // Fluids never drop: a water→air edit reaches the server's break path
        // when a bucket scoops a source (the scoop routes through the block
        // edit funnel), and dropping a WATER block for it is nonsense.
        if (brokenBlock == BlockType.WATER) return null;
        // Mining substitutions: a few blocks drop something other than
        // themselves. Most fall through to the brokenBlock itself.
        if (brokenBlock == BlockType.STONE) return BlockType.COBBLESTONE;
        if (brokenBlock == BlockType.RED_SANDSTONE) return BlockType.COBBLED_RED_SANDSTONE;
        if (brokenBlock == BlockType.SANDSTONE) return BlockType.COBBLED_SANDSTONE;
        if (brokenBlock == BlockType.GRASS) return BlockType.DIRT;
        // Future: IRON_ORE / COAL_ORE should drop ingot/coal items here once
        // those items exist. Currently they drop themselves via the fallthrough.
        return brokenBlock;
    }

    public static boolean dropsInState(BlockType block, String state) {
        if (block == BlockType.BLUEBERRY_BUSH) {
            FrozenBlueberryBushState s =
                    FrozenBlueberryBushState.parse(state);
            return s != null && s.isRipe();
        }
        return true;
    }

    /** What {@code DropUtil.handleBlockBroken} spawned for one block, in its order. */
    public static List<FrozenBlockDropTables.RolledDrop> of(BlockType brokenBlock, String brokenState, ItemType toolItem, int layers, Random random) {
        List<FrozenBlockDropTables.RolledDrop> out = new ArrayList<>();
        if (brokenBlock == BlockType.AIR || !dropsInState(brokenBlock, brokenState)) return out;
        if (brokenBlock == BlockType.WHEAT_CROP && FrozenWheatStage.parse(brokenState) != FrozenWheatStage.RIPE) {
            out.add(new FrozenBlockDropTables.RolledDrop(ItemType.WHEAT_SEEDS, 1));
            return out;
        }
        List<FrozenBlockDropTables.RolledDrop> rolled = FrozenBlockDropTables.roll(brokenBlock, toolItem, random);
        if (rolled != null) return rolled;
        if (brokenBlock == BlockType.SNOW) {
            if (layers <= 0) return out;
            boolean shovel = toolItem == ItemType.STONE_SHOVEL || toolItem == ItemType.WOODEN_SHOVEL;
            out.add(new FrozenBlockDropTables.RolledDrop(shovel ? ItemType.SNOWBALL : BlockType.SNOW, layers));
            return out;
        }
        BlockType dropType = getBlockDrop(brokenBlock);
        if (dropType != null) out.add(new FrozenBlockDropTables.RolledDrop(dropType, 1));
        return out;
    }

    private FrozenBrokenDrops() {
    }
}
