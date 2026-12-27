package com.stonebreak.blocks.workbench;

import com.openmason.engine.util.BlockPos;
import com.stonebreak.blocks.BlockMeta;
import com.stonebreak.blocks.container.SlotGridState;
import com.stonebreak.items.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Items left in a workbench from when it held a 3×3 crafting grid. Workbenches store nothing now,
 * but older worlds still carry {@code workbench:grid=B:5:3|...} block states whose items belong to
 * someone: they come back when the bench is used or broken.
 */
public final class LegacyWorkbenchGrid {

    private static final String STATE_PREFIX = "workbench:";
    private static final int SLOT_COUNT = 9;

    private LegacyWorkbenchGrid() {
    }

    /** Whether a block state's payload is an old workbench grid. */
    public static boolean isGrid(String payload) {
        return payload != null && payload.startsWith(STATE_PREFIX);
    }

    /** The items an old grid still holds; empty for any other block state. */
    public static List<ItemStack> itemsIn(String rawState) {
        String payload = BlockMeta.payload(rawState);
        if (!isGrid(payload)) return List.of();
        SlotGridState grid = new SlotGridState(STATE_PREFIX, SLOT_COUNT, new BlockPos(0, 0, 0));
        grid.loadStateString(payload);
        List<ItemStack> items = new ArrayList<>();
        for (ItemStack s : grid.getSlots()) {
            if (!s.isEmpty()) items.add(s);
        }
        return items;
    }
}
