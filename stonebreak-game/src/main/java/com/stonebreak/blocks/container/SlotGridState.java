package com.stonebreak.blocks.container;

import com.stonebreak.items.StackRow;
import com.stonebreak.util.BlockPos;

import java.lang.foreign.MemorySegment;

/** A block that is nothing but a grid of item slots: a chest's 27, a meat rack's hooks. State: {@code <prefix>grid=<stack>|<stack>|...}. */
public class SlotGridState extends BlockHolder {

    /** One by itself, empty. */
    public SlotGridState(int kind, BlockPos pos) {
        super(kind, pos);
    }

    protected SlotGridState(BlockPos pos, MemorySegment holder) {
        super(pos, holder);
    }

    /** The live slots, row by row: always the same object, so an open screen and a goblin camp follow the block. */
    public StackRow getSlots() {
        return slots();
    }

    public int slotCount() {
        return slots().size();
    }

    public boolean isEmpty() {
        return lastFilled() < 0;
    }
}
