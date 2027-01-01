package com.stonebreak.blocks.waterplants;

import com.stonebreak.abi.WorldAbi;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.ItemType;
import com.stonebreak.util.DropUtil;
import com.stonebreak.world.DetachedRegion;
import com.stonebreak.world.TestWorld;
import com.stonebreak.world.operations.WorldConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;

/** Kelp in a real pool (sand at y 27, water y 28-35, so a plant crosses a cube border): growth, regrowth, and saving. */
class KelpTest {

    private static final int X = 4, Z = 4, FLOOR = 27, SURFACE = 35;
    /** Ticks in which any plant here grows all the way: 90 s a block. */
    private static final int LONG = 90 * 20 * (SURFACE - FLOOR);

    private TestWorld world;
    private MockedStatic<DropUtil> dropUtil;
    private final List<BlockType> drops = new ArrayList<>();

    @BeforeEach
    void setUp() {
        ItemType.values();
        world = new TestWorld(new WorldConfiguration(4, 1), 1L, true);
        for (int x = 1; x < 8; x++) {
            for (int z = 1; z < 8; z++) {
                boolean wall = x == 1 || x == 7 || z == 1 || z == 7;
                world.setBlockAt(x, FLOOR, z, BlockType.SAND);
                for (int y = FLOOR + 1; y <= SURFACE + 2; y++) {
                    world.setBlockAt(x, y, z, wall ? BlockType.STONE : y <= SURFACE ? BlockType.WATER : BlockType.AIR);
                }
            }
        }
        dropUtil = mockStatic(DropUtil.class, Mockito.CALLS_REAL_METHODS);
        dropUtil.when(() -> DropUtil.createBlockDrop(any(), any(), any(), any())).thenAnswer(inv -> {
            drops.add(inv.getArgument(2));
            return null;
        });
    }

    @AfterEach
    void tearDown() {
        dropUtil.close();
        world.cleanup();
    }

    /** Blocks of kelp standing gaplessly on the floor; nothing else in the column may be kelp. */
    private int height() {
        int height = 0;
        while (world.getBlockAt(X, FLOOR + 1 + height, Z) == BlockType.KELP) {
            height++;
        }
        for (int y = FLOOR + 1 + height; y <= SURFACE + 2; y++) {
            assertEquals(y <= SURFACE ? BlockType.WATER : BlockType.AIR, world.getBlockAt(X, y, Z), "y " + y);
        }
        return height;
    }

    private void plant() {
        assertTrue(WaterPlants.canPlantAt(world, BlockType.KELP, X, FLOOR + 1, Z));
        world.setBlockAt(X, FLOOR + 1, Z, BlockType.KELP);
    }

    private void grow(int ticks) {
        world.advance(WorldAbi.SBG_SYSTEM_KELP, ticks);
    }

    /** Tips that grow. */
    private int growing() {
        return world.waiting(WorldAbi.SBG_SYSTEM_KELP);
    }

    private int remainingAt(int y) {
        return world.remainingTicks(WorldAbi.SBG_SYSTEM_KELP, X, y, Z);
    }

    @Test
    void growsOneBlockAtATimeUntilJustBelowTheSurfaceAndThenRests() {
        plant();
        assertEquals(1, growing());
        grow(45 * 20 - 1);
        assertEquals(1, height(), "never sooner than 45 s");
        grow(45 * 20 + 1);
        assertEquals(2, height(), "never later than 90 s");
        assertEquals(1, growing(), "only its tip grows");
        grow(LONG);
        assertEquals(SURFACE - FLOOR - 1, height(), "the top water cell stays free");
        assertEquals(0, growing(), "full-grown: nothing left to time");
        assertEquals(List.of(), drops);
    }

    @Test
    void aCutPlantGrowsBackFromWhatIsLeftAndLosesWhatStoodAbove() {
        for (int y = FLOOR + 1; y < SURFACE; y++) {
            world.setBlockAt(X, y, Z, BlockType.KELP); // as worldgen leaves one: full-grown
        }
        assertEquals(0, growing());
        world.setBlockAt(X, FLOOR + 3, Z, BlockType.AIR); // the break itself: its own drop is the server handler's
        assertEquals(2, height());
        assertEquals(SURFACE - FLOOR - 1 - 3, drops.size());
        assertTrue(remainingAt(FLOOR + 2) > 0);
        grow(LONG);
        assertEquals(SURFACE - FLOOR - 1, height());

        world.setBlockAt(X, FLOOR + 1, Z, BlockType.AIR);
        assertEquals(0, height(), "cut at the root it is gone");
        assertEquals(0, growing());
    }

    @Test
    void risingWaterSetsAFullGrownPlantGrowingAndALidStopsIt() {
        plant();
        grow(LONG);
        world.setBlockAt(X, SURFACE + 1, Z, BlockType.WATER);
        assertEquals(1, growing());
        world.setBlockAt(X, SURFACE + 1, Z, BlockType.STONE);
        assertEquals(0, growing());
        grow(LONG);
        assertEquals(BlockType.WATER, world.getBlockAt(X, SURFACE, Z));
    }

    @Test
    void runningWaterIsWaitedOut() {
        plant();
        world.setWaterValueAt(X, FLOOR + 2, Z, 3);
        grow(LONG);
        assertEquals(1, height());
        world.setWaterValueAt(X, FLOOR + 2, Z, 0);
        grow(200);
        assertEquals(2, height());
    }

    @Test
    void itsTimerIsSavedWithTheCube() {
        plant();
        grow(400);
        int left = remainingAt(FLOOR + 1);
        assertEquals(List.of(left), List.copyOf(DetachedRegion.timers(world.getCube(0, 0, 0), "kelp").values()));
        world.reloadCube(0, 0, 0);
        assertEquals(left, remainingAt(FLOOR + 1));
        assertFalse(left <= 0);
    }

    @Test
    void kelpAndSeaweedDoNotRootOnEachOther() {
        plant();
        assertFalse(WaterPlants.canPlantAt(world, BlockType.SEAWEED, X, FLOOR + 2, Z));
        assertTrue(WaterPlants.canPlantAt(world, BlockType.KELP, X, FLOOR + 2, Z));
        assertTrue(world.isWaterSourceAt(X, FLOOR + 1, Z), "its cell is still water");
    }
}
