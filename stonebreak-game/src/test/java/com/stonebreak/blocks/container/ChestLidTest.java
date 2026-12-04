package com.stonebreak.blocks.container;

import com.openmason.engine.util.BlockPos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.anim.AnimatedBlockRegistry;
import com.stonebreak.blocks.anim.AnimatedBlockShapes;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The chest's lid: the REAL SB_Chest.sbo carries Open/Closed state clips (so the block is drawn by
 * the animated block renderer), and the registry's lid flag picks between them.
 */
class ChestLidTest {

    @Test
    void chestIsAnAnimatedBlock() {
        assertTrue(AnimatedBlockRegistry.isAnimatedType(BlockType.CHEST));
    }

    @Test
    void closedChestFitsItsCellAndTheOpenLidRisesAboveIt() {
        float[] closed = AnimatedBlockShapes.settledModelAabb(BlockType.CHEST, ChestRegistry.LID_CLOSED);
        float[] open = AnimatedBlockShapes.settledModelAabb(BlockType.CHEST, ChestRegistry.LID_OPEN);
        for (int i = 0; i < 3; i++) {
            assertTrue(closed[i] >= -0.5f - 1e-4f && closed[i + 3] <= 0.5f + 1e-4f,
                    "closed chest must stay inside its cell on axis " + i);
        }
        assertEquals(closed[1], open[1], 1e-4f, "the body stays put");
        assertTrue(open[4] > closed[4] + 0.2f, "an open lid stands up above the closed chest");
    }

    @Test
    void lidFlagSelectsTheState() {
        ChestRegistry chests = new ChestRegistry();
        BlockPos pos = new BlockPos(3, 64, -7);
        assertEquals(ChestRegistry.LID_CLOSED, chests.lidState(pos));
        chests.setLidOpen(pos, true);
        assertTrue(chests.isLidOpen(pos));
        assertEquals(ChestRegistry.LID_OPEN, chests.lidState(pos));
        assertFalse(chests.isLidOpen(new BlockPos(3, 64, -6)));
        chests.setLidOpen(pos, false);
        assertEquals(ChestRegistry.LID_CLOSED, chests.lidState(pos));
    }
}
