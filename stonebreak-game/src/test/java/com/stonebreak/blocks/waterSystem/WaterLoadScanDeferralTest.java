package com.stonebreak.blocks.waterSystem;

import com.stonebreak.abi.WorldAbi;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.util.SimClock;
import com.stonebreak.world.DetachedRegion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #345: a cube's water load scan runs on the sim's next logical tick, not inside the cube
 * install — a reload installs hundreds of cubes in one server tick, and scanning each inline pushed
 * that tick past 50 ms. The scan must still find exposed water, skip cubes that left before it ran,
 * and not miss water in an otherwise dry cube.
 */
@Tag("regression")
class WaterLoadScanDeferralTest {

    private DetachedRegion world;

    @BeforeEach
    void setUp() {
        SimClock.use(() -> 1L); // no scan is put off for want of time
    }

    @AfterEach
    void tearDown() {
        world.cleanup();
        SimClock.use(null);
    }

    private int waiting() {
        return world.waiting(WorldAbi.SBG_SYSTEM_WATER);
    }

    private void tick() {
        world.advance(WorldAbi.SBG_SYSTEM_WATER, 1);
    }

    /** One 32^3 cube (0, 0, 0) plus a cube of headroom above, everything else unloaded. */
    private static DetachedRegion worldWithExposedWater() {
        DetachedRegion world = new DetachedRegion(32, 64, 32);
        putExposedWater(world);
        return world;
    }

    private static void putExposedWater(DetachedRegion world) {
        world.put(5, 20, 5, BlockType.STONE);
        world.put(5, 21, 5, BlockType.WATER); // air beside it: exposed
    }

    @Test
    void scanRunsOnTheNextTick() {
        world = worldWithExposedWater();
        world.reloadCube(0, 0, 0);
        assertEquals(0, waiting(), "the install itself schedules nothing");

        tick();
        assertTrue(waiting() > 0, "the deferred scan registers the exposed water");
    }

    @Test
    void cubeUnloadedBeforeItsScanIsSkipped() {
        world = worldWithExposedWater();
        world.reloadCube(0, 0, 0);
        world.leave(0, 0, 0);
        putExposedWater(world); // a scan that was still to come would find it

        tick();
        assertEquals(0, waiting());
    }

    @Test
    void waterBodyOverAirExposesOnlyItsBottomLayer() {
        // y 16..31 of the cube is water over air: only its bottom layer can flow.
        world = new DetachedRegion(32, 32, 32);
        for (int y = 16; y < 32; y++) world.fillLayer(y, BlockType.WATER);
        world.reloadCube(0, 0, 0);
        tick();
        assertEquals(32 * 32, waiting());
    }

    @Test
    void flowingValuesAreScheduledEvenWhenEnclosed() {
        world = new DetachedRegion(32, 32, 32);
        world.fillLayer(0, BlockType.STONE);
        world.fillLayer(1, BlockType.WATER);
        world.fillLayer(2, BlockType.STONE);
        world.setWaterValueAt(7, 1, 7, 3); // flowing, enclosed by water and stone: not exposed, but has a value
        world.reloadCube(0, 0, 0);
        tick();
        assertEquals(1, waiting());
    }
}
