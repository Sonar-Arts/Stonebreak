package com.stonebreak.mobs.entities;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Where no wall is involved, drops on the engine's solver (issue #442) move as they did on their own resolver. */
class DropPhysicsParityTest {

    private static final float TICK = 0.05f;

    private static World plain(BlockType layer, float snowHeight) {
        World world = mock(World.class);
        EntityManager em = mock(EntityManager.class);
        when(em.getAllEntities()).thenReturn(List.of());
        when(world.getEntityManager()).thenReturn(em);
        when(world.getBlockAt(anyLong(), anyLong(), anyLong())).thenAnswer(inv -> {
            long y = inv.getArgument(1, Long.class);
            return y < 64 ? BlockType.DIRT : y == 64 ? layer : BlockType.AIR;
        });
        when(world.getSnowHeight(anyLong(), anyLong(), anyLong())).thenReturn(snowHeight);
        return world;
    }

    /**
     * @param sameRest whether the bounces are comparable too: they part by a tick's friction at most, because the
     *                 old ground probe called a drop landed 1 cm above the floor
     */
    private static void compare(World world, String what, boolean sameRest) {
        Random random = new Random(442);
        for (int run = 0; run < 60; run++) {
            Vector3d at = new Vector3d(8 + random.nextDouble(), 65.2 + random.nextDouble() * 12, 8 + random.nextDouble());
            Vector3f v = new Vector3f(random.nextFloat() * 6 - 3, random.nextFloat() * 8 - 4, random.nextFloat() * 6 - 3);
            FrozenDropPhysics old = new FrozenDropPhysics(world, at, v);
            Entity drop = BlockDrop.createDropWithVelocity(world, at, BlockType.DIRT, v);
            boolean landed = false;
            for (int i = 0; i < 200; i++) {
                old.tick(TICK);
                drop.update(TICK);
                landed |= old.onGround || drop.isOnGround();
                if (!landed) {
                    assertEquals(0, old.position.distance(drop.getPosition()), 1e-6, what + ": flight, tick " + i);
                }
            }
            assertTrue(old.onGround && drop.isOnGround(), what + ": both on the ground");
            assertEquals(old.position.y, drop.getPosition().y, 1e-5, what + ": rest height");
            if (sameRest) {
                assertEquals(0, old.position.distance(drop.getPosition()), 0.5, what + ": rest place");
            }
        }
    }

    @Test
    void openGround() {
        compare(plain(BlockType.AIR, 0f), "ground", true);
    }

    @Test
    void throughFlowers() {
        compare(plain(BlockType.ROSE, 0f), "flowers", true);
    }

    /**
     * Intended difference: the old resolver put a drop back on a partial block's surface every tick, so its bounce
     * never left the snow (it slid along with an upward speed it could not use). It bounces there now.
     */
    @Test
    void ontoSnowUpToTheFirstBounce() {
        compare(plain(BlockType.SNOW, 0.375f), "snow", false);
    }
}
