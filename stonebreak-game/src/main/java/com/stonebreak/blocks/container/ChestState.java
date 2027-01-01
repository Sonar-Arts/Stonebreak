package com.stonebreak.blocks.container;

import com.stonebreak.abi.ContainersAbi;
import com.stonebreak.util.BlockPos;

import java.lang.foreign.MemorySegment;

/** A placed chest's 27 slots, three rows of nine. A goblin camp keeps its stash in one. */
public final class ChestState extends SlotGridState {

    public static final String STATE_PREFIX = "chest:";
    public static final int SLOT_COUNT = ContainersAbi.SBG_CHEST_SLOTS;
    public static final int COLS = 9;

    public ChestState(BlockPos pos) {
        super(ContainersAbi.SBG_CHEST, pos);
    }

    ChestState(BlockPos pos, MemorySegment holder) {
        super(pos, holder);
    }

    public static boolean isChestState(String raw) {
        return raw != null && raw.startsWith(STATE_PREFIX);
    }
}
