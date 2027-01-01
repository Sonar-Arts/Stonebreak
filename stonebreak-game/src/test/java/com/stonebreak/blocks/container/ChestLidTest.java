package com.stonebreak.blocks.container;

import com.stonebreak.util.BlockPos;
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
    void localPredictionFlagsOnlyItsChest() {
        ChestRegistry chests = new Containers(null, null).chests();
        BlockPos pos = new BlockPos(3, 64, -7);
        chests.setLidOpen(pos, true);
        assertTrue(chests.isLidOpen(pos));
        assertFalse(chests.isLidOpen(new BlockPos(3, 64, -6)));
        chests.setLidOpen(pos, false);
        assertFalse(chests.isLidOpen(pos));
    }

    @Test
    void theChestTurnsToFaceItsPlacerAndStoneDoesNot() {
        assertTrue(com.stonebreak.blocks.SboFacing.enabled(BlockType.CHEST), "SB_Chest.sbo sets gameProperties.facing");
        assertFalse(com.stonebreak.blocks.SboFacing.enabled(BlockType.STONE), "off by default");
        // Looking north (-Z) at the spot: the front comes round to face the placer, south.
        assertEquals(com.openmason.engine.model.Facing.SOUTH,
                com.stonebreak.blocks.SboFacing.placedFacing(0f, -1f));
        assertEquals(com.openmason.engine.model.Facing.WEST,
                com.stonebreak.blocks.SboFacing.placedFacing(1f, 0f));
    }

    @Test
    void theModelBoxTurnsWithTheFacingAndFollowsTheServersLid() {
        com.stonebreak.world.World world = com.stonebreak.world.World.createDetached(
                new com.stonebreak.world.operations.WorldConfiguration(), 1L);
        try {
            world.setBlockAt(4, 20, 4, BlockType.CHEST);
            world.getChestRegistry().onBlockPlaced(world, 4, 20, 4);
            float[] south = AnimatedBlockShapes.worldAabb(world, 4, 20, 4, BlockType.CHEST);
            world.setBlockFacing(4, 20, 4, com.openmason.engine.model.Facing.EAST);
            float[] east = AnimatedBlockShapes.worldAabb(world, 4, 20, 4, BlockType.CHEST);
            assertEquals(south[3] - south[0], east[5] - east[2], 1e-4f, "a quarter turn swaps width and depth");
            assertEquals(south[5] - south[2], east[3] - east[0], 1e-4f);
            assertTrue(Math.abs((south[3] - south[0]) - (south[5] - south[2])) > 0.05f, "the chest is not square");

            world.setBlockAnimState(4, 20, 4, ChestRegistry.LID_OPEN);
            float[] open = AnimatedBlockShapes.worldAabb(world, 4, 20, 4, BlockType.CHEST);
            assertTrue(open[4] > east[4] + 0.2f, "the server's open lid stands above the closed chest");
        } finally {
            world.cleanup();
        }
    }
}
