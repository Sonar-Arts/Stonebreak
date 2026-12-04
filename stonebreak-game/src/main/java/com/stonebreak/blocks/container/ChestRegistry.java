package com.stonebreak.blocks.container;

import com.openmason.engine.util.BlockPos;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The world's chests; see {@link SlotGridRegistry}.
 *
 * <p>Also tracks which chests have their lid up, so the animated block renderer can play the SBO's
 * {@link #LID_OPEN} / {@link #LID_CLOSED} state clips. Lids are view state only: never persisted,
 * never part of the state string (slot edits and lid swings must not remesh or resave the chunk).
 * Today only the local chest screen raises a lid.
 */
public class ChestRegistry extends SlotGridRegistry<ChestState> {

    /** SBO state names of {@code SB_Chest.sbo}. */
    public static final String LID_OPEN = "Open";
    public static final String LID_CLOSED = "Closed";

    private final Set<BlockPos> openLids = ConcurrentHashMap.newKeySet();

    public ChestRegistry() {
        super(ChestState::new, ChestState::isChestState);
    }

    public void setLidOpen(BlockPos pos, boolean open) {
        if (pos == null) return;
        if (open) openLids.add(pos);
        else openLids.remove(pos);
    }

    public boolean isLidOpen(BlockPos pos) {
        return openLids.contains(pos);
    }

    /** The SBO state the chest at {@code pos} draws in. */
    public String lidState(BlockPos pos) {
        return isLidOpen(pos) ? LID_OPEN : LID_CLOSED;
    }
}
