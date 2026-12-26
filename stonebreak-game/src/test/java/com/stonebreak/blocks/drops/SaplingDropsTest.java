package com.stonebreak.blocks.drops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.gameplay.SboGameplay;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemType;
import com.stonebreak.world.generation.features.VegetationGenerator.TreeKind;
import com.stonebreak.world.growth.SaplingGrowthSystem;

/** Every tree can be replanted: its leaves drop themselves, now and then its own sapling, and the bananas they always did. */
class SaplingDropsTest {

    private static final Map<TreeKind, BlockType> SAPLINGS = Map.of(
        TreeKind.OAK, BlockType.OAK_SAPLING, TreeKind.ELM, BlockType.ELM_SAPLING, TreeKind.PINE, BlockType.PINE_SAPLING,
        TreeKind.CYPRESS, BlockType.CYPRESS_SAPLING, TreeKind.DRY_OAK, BlockType.DRY_OAK_SAPLING);

    private static Map<Item, Float> chances(BlockType leaves) {
        SboGameplay.DropData table = BlockDropTables.tableFor(leaves);
        assertNotNull(table, leaves.name() + " has a drop table");
        List<SboGameplay.DropEntry> lines = table.dropsFor(null);
        Map<Item, Float> out = new HashMap<>();
        for (SboGameplay.DropEntry line : lines) {
            Item item = BlockDropTables.resolveItem(line.objectId());
            assertNotNull(item, leaves.name() + " drops unknown " + line.objectId());
            assertEquals(1, line.minCount());
            assertEquals(1, line.maxCount());
            out.put(item, line.chance());
        }
        return out;
    }

    @Test
    void everyTreesLeavesDropItsSapling() {
        for (TreeKind kind : TreeKind.values()) {
            BlockType leaves = kind.leavesBlock();
            Map<Item, Float> chances = chances(leaves);
            assertEquals(1.0f, chances.get(leaves), leaves.name() + " drops itself");
            assertEquals(0.15f, chances.get(SAPLINGS.get(kind)), leaves.name() + " drops its own sapling");
        }
    }

    @Test
    void oakElmAndPineLeavesStillDropBananas() {
        for (BlockType leaves : new BlockType[] {BlockType.LEAVES, BlockType.ELM_LEAVES, BlockType.PINE_LEAVES}) {
            assertEquals(0.05f, chances(leaves).get(ItemType.BANANA), leaves.name());
        }
    }

    @Test
    void saplingsArePlantsThatDropThemselves() {
        for (BlockType sapling : SAPLINGS.values()) {
            assertTrue(SaplingGrowthSystem.isSapling(sapling), sapling.name() + " grows");
            assertFalse(sapling.isSolid(), sapling.name() + " is walked through");
            assertTrue(sapling.passesProjectiles(), sapling.name());
            assertNull(BlockDropTables.tableFor(sapling), sapling.name() + " drops itself by the built-in rule");
        }
    }
}
