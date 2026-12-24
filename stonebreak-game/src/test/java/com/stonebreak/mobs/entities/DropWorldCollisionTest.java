package com.stonebreak.mobs.entities;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.ItemType;
import com.stonebreak.world.TestWorld;
import com.stonebreak.world.operations.WorldConfiguration;
import com.stonebreak.world.physics.WorldPhysics;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Drops as engine bodies (issue #442): walls and ceilings stop them, and blocks placed onto them let them out. */
class DropWorldCollisionTest {

    private static final float TICK = 0.05f;
    private static final int FLOOR = 10;
    private static final double REST_Y = FLOOR + 1 + 0.125;

    private TestWorld world;

    @BeforeEach
    void setUp() {
        world = new TestWorld(new WorldConfiguration(8, 4), 1L, true);
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                world.setBlockRaw(x, FLOOR, z, BlockType.STONE);
            }
        }
    }

    @AfterEach
    void tearDown() {
        world.cleanup();
    }

    private Entity drop(double x, double y, double z, float vx, float vy, float vz) {
        Entity drop = new ItemDrop(world, new Vector3d(x, y, z), ItemType.STICK, 1);
        drop.setVelocity(new Vector3f(vx, vy, vz));
        return drop;
    }

    private void run(Entity drop, int ticks) {
        for (int i = 0; i < ticks; i++) {
            drop.update(TICK);
        }
    }

    private boolean insideABlock(Entity drop) {
        Vector3d p = drop.getPosition();
        double h = 0.125;
        return WorldPhysics.of(world).overlaps(p.x - h, p.y - h, p.z - h, p.x + h, p.y + h, p.z + h,
            WorldPhysics.DROP_MASK);
    }

    private void assertRestsAt(Entity drop, double x, double y, double z) {
        assertFalse(insideABlock(drop), "not inside a block: " + drop.getPosition());
        assertTrue(drop.isOnGround());
        assertEquals(x, drop.getPosition().x, 1e-3);
        assertEquals(y, drop.getPosition().y, 1e-3);
        assertEquals(z, drop.getPosition().z, 1e-3);
    }

    @Test
    void aWallStopsADropAtAnySpeed() {
        for (int y = 11; y <= 14; y++) {
            for (int z = 0; z < 16; z++) {
                world.setBlockRaw(10, y, z, BlockType.STONE);
            }
        }
        for (float speed : new float[] {3f, 20f, 100f}) { // 100: five blocks a tick, past the wall
            Entity drop = drop(8.5, 12.5, 8.5, speed, 0f, 0f);
            for (int i = 0; i < 100; i++) {
                drop.update(TICK);
                assertFalse(insideABlock(drop), "speed " + speed + ", tick " + i);
            }
            assertRestsAt(drop, 10 - 0.125, REST_Y, 8.5);
        }
    }

    @Test
    void aCeilingStopsARisingDrop() {
        world.setBlockRaw(8, 12, 8, BlockType.STONE);
        Entity drop = drop(8.5, 11.5, 8.5, 0f, 30f, 0f);
        drop.update(TICK);
        assertEquals(12 - 0.125, drop.getPosition().y, 1e-6);
        run(drop, 60);
        assertRestsAt(drop, 8.5, REST_Y, 8.5);
    }

    @Test
    void aBlockPlacedOntoARestingDropPushesItOutTheOpenSide() {
        Entity drop = drop(8.5, 11.125, 8.5, 0f, 0f, 0f);
        run(drop, 20);
        world.setBlockRaw(9, 11, 8, BlockType.STONE);
        world.setBlockRaw(8, 11, 9, BlockType.STONE);
        world.setBlockRaw(8, 11, 7, BlockType.STONE);
        world.setBlockRaw(8, 11, 8, BlockType.STONE);
        run(drop, 60);
        assertRestsAt(drop, 7.5, REST_Y, 8.5);
    }

    @Test
    void aBlockPlacedOntoADropWithNoOpenSideLiftsItOnTop() {
        Entity drop = drop(8.5, 11.125, 8.5, 0f, 0f, 0f);
        run(drop, 20);
        for (int[] c : new int[][] {{9, 8}, {7, 8}, {8, 9}, {8, 7}, {8, 8}}) {
            world.setBlockRaw(c[0], 11, c[1], BlockType.STONE);
        }
        run(drop, 60);
        assertRestsAt(drop, 8.5, REST_Y + 1, 8.5);
    }

    @Test
    void aBlockPlacedBesideADropNudgesItOutOfTheFace() {
        Entity drop = drop(8.95, 11.125, 8.5, 0f, 0f, 0f); // its edge reaches into x = 9
        run(drop, 20);
        world.setBlockRaw(9, 11, 8, BlockType.STONE);
        run(drop, 5);
        assertRestsAt(drop, 9 - 0.125, REST_Y, 8.5);
    }

    @Test
    void anAnimatedBlockPlacedOntoADropCarriesItOnItsCollisionHeight() {
        float height = BlockType.CHEST.getCollisionHeight();
        Entity drop = drop(8.5, 11.125, 8.5, 0f, 0f, 0f);
        run(drop, 20);
        world.setBlockRaw(8, 11, 8, BlockType.CHEST);
        run(drop, 60);
        assertFalse(insideABlock(drop));
        assertTrue(drop.isOnGround());
        if (height < 1f) {
            assertEquals(11 + height + 0.125, drop.getPosition().y, 1e-3);
        }
    }

    @Test
    void snowPilingUpUnderADropRaisesIt() {
        Entity drop = drop(8.5, 11.125, 8.5, 0f, 0f, 0f);
        run(drop, 20);
        world.setBlockRaw(8, 11, 8, BlockType.SNOW);
        for (int layers = 1; layers <= 7; layers++) {
            world.getSnowLayerManager().setSnowLayers(8, 11, 8, layers);
            run(drop, 3);
            assertRestsAt(drop, 8.5, REST_Y + layers / 8.0, 8.5);
        }
    }

    @Test
    void breakingTheBlockUnderADropLetsItFall() {
        world.setBlockRaw(8, 11, 8, BlockType.STONE);
        Entity drop = drop(8.5, 12.125, 8.5, 0f, 0f, 0f);
        run(drop, 20);
        assertRestsAt(drop, 8.5, REST_Y + 1, 8.5);
        world.setBlockRaw(8, 11, 8, BlockType.AIR);
        run(drop, 60);
        assertRestsAt(drop, 8.5, REST_Y, 8.5);
    }
}
