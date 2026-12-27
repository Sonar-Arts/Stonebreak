package com.stonebreak.blocks.workbench;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Items an older version left in a workbench are still found. */
class LegacyWorkbenchGridTest {

    @Test
    void theItemsOfAnOldGrid() {
        List<ItemStack> items = LegacyWorkbenchGrid.itemsIn("workbench:grid=B:" + BlockType.DIRT.getId()
                + ":5||||I:" + ItemType.STICK.getId() + ":2||||");
        assertEquals(2, items.size());
        assertEquals(BlockType.DIRT, items.get(0).getItem());
        assertEquals(5, items.get(0).getCount());
        assertEquals(ItemType.STICK, items.get(1).getItem());
        assertEquals(2, items.get(1).getCount());
    }

    @Test
    void anythingElseHoldsNothing() {
        assertTrue(LegacyWorkbenchGrid.itemsIn(null).isEmpty());
        assertTrue(LegacyWorkbenchGrid.itemsIn("workbench:").isEmpty());
        assertTrue(LegacyWorkbenchGrid.itemsIn("workbench:grid=").isEmpty());
        assertTrue(LegacyWorkbenchGrid.itemsIn("furnace:state=Lit").isEmpty());
        assertTrue(LegacyWorkbenchGrid.itemsIn("chest:grid=B:3:1").isEmpty());
    }
}
