package com.stonebreak.rendering.gameWorld.water;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.waterSystem.WaterHeightUtil;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The water surface at the eye is measured from the world: a lake has its own, the sea only stands in. */
class WaterSurfaceTest {

    private World world;
    private final WaterSurface surface = new WaterSurface();

    @BeforeEach
    void setUp() {
        world = World.createDetached(new WorldConfiguration(), 5L);
    }

    @AfterEach
    void tearDown() {
        world.cleanup();
    }

    /** A column of water over stone: cells {@code bottom .. top} at (x, z). */
    private void lake(long x, long z, long bottom, long top) {
        assertTrue(world.setBlockAt(x, bottom - 1, z, BlockType.STONE));
        for (long y = bottom; y <= top; y++) {
            assertTrue(world.setBlockAt(x, y, z, BlockType.WATER));
        }
    }

    @Test
    void anEyeInsideALakeFindsThatLakesSurface() {
        lake(3, 4, 150, 160);
        surface.update(world, new Vector3d(3.5, 152.4, 4.5));
        assertTrue(surface.measured());
        assertTrue(surface.submerged());
        assertEquals(160 + WaterHeightUtil.MAX_WATER_HEIGHT, surface.y(), 1e-4f);
    }

    @Test
    void anEyeAboveWaterFindsTheSurfaceUnderIt() {
        lake(3, 4, 150, 160);
        surface.update(world, new Vector3d(3.5, 170.0, 4.5));
        assertTrue(surface.measured());
        assertFalse(surface.submerged());
        assertEquals(160 + WaterHeightUtil.MAX_WATER_HEIGHT, surface.y(), 1e-4f);
    }

    @Test
    void groundUnderTheEyeMeansNoWaterThere() {
        lake(3, 4, 150, 160);
        assertTrue(world.setBlockAt(3, 165, 4, BlockType.STONE));
        surface.update(world, new Vector3d(3.5, 170.0, 4.5));
        assertFalse(surface.measured());
        assertEquals(WaterSurface.SEA, surface.y());
    }

    @Test
    void theSeaStandsInWhereNothingIsInReach() {
        surface.update(world, new Vector3d(100.5, 300.0, 100.5));
        assertFalse(surface.measured());
        assertFalse(surface.submerged());
        assertEquals(WorldConfiguration.SEA_LEVEL - 0.125f, surface.y());
        surface.update(null, new Vector3d(0, 0, 0));
        assertEquals(WaterSurface.SEA, surface.y());
    }
}
