package com.stonebreak.world;

import com.stonebreak.abi.WorldAbi;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.util.BlockPos;
import com.stonebreak.world.operations.WorldConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Who may use the native world when, and where the failure of a listener comes out. */
class WorldOwnershipTest {

    private static World world() {
        World world = World.createDetached(new WorldConfiguration(4, 1), 1L);
        for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) world.setBlockAt(x, 69, z, BlockType.STONE);
        return world;
    }

    /** When the server thread hangs, the game closes the world from another one. Nothing may be freed under the tick. */
    @Test
    @Timeout(30)
    void closingWaitsForARunningTick() throws Exception {
        World world = world();
        CountDownLatch inTick = new CountDownLatch(1), goOn = new CountDownLatch(1), closed = new CountDownLatch(1);
        AtomicReference<Throwable> failed = new AtomicReference<>();
        world.setBlockAt(0, 72, 0, BlockType.WATER);
        world.serverSinks().setBlockSink((x, y, z, type) -> {
            inTick.countDown();
            try {
                goOn.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
        Thread ticks = new Thread(() -> {
            try {
                for (int i = 0; i < 20; i++) world.updateSimulation(0.05f);
            } catch (Throwable t) {
                failed.set(t);
            }
        });
        ticks.start();
        assertTrue(inTick.await(20, TimeUnit.SECONDS), "no water flowed");
        Thread closes = new Thread(() -> {
            world.cleanup();
            closed.countDown();
        });
        closes.start();
        assertFalse(closed.await(200, TimeUnit.MILLISECONDS), "closed under a running tick");
        goOn.countDown();
        assertTrue(closed.await(20, TimeUnit.SECONDS));
        ticks.join();
        assertNull(failed.get());
        assertEquals(BlockType.AIR, world.getBlockAt(0, 69, 0), "a closed world is empty");
        assertFalse(world.setBlockAt(0, 69, 0, BlockType.DIRT));
    }

    @Test
    void whatAListenerThrowsComesOutOfTheCallThatLedToIt() {
        World world = world();
        world.setBlockAt(1, 70, 0, BlockType.CHEST);
        world.getChestRegistry().onBlockPlaced(world, 1, 70, 0);
        world.setBlockMetaListener((x, y, z) -> {
            throw new IllegalArgumentException("lid");
        });
        // Through the containers, which reach the world in C++.
        assertEquals("lid", assertThrows(IllegalArgumentException.class, () -> world.getChestRegistry().setViewing(world, new BlockPos(1, 70, 0), 1, true)).getMessage());
        assertTrue(world.setBlockAt(2, 70, 0, BlockType.DIRT), "and not out of the next one");
        assertEquals(BlockType.DIRT, world.getBlockAt(2, 70, 0));
        world.cleanup();
    }

    @Test
    void aCallFromAListenerDoesNotTakeAnEarlierFailureForItsOwn() {
        World world = world();
        world.setBlockAt(0, 72, 0, BlockType.WATER);
        StringBuilder heard = new StringBuilder();
        world.serverSinks().setWaterSink((x, y, z, value) -> {
            world.setBlockAt(3, 75, 3, heard.length() % 2 == 0 ? BlockType.DIRT : BlockType.STONE); // comes back whole
            heard.append('w');
        });
        world.serverSinks().setBlockSink((x, y, z, type) -> {
            throw new IllegalStateException("first");
        });
        assertEquals("first", assertThrows(IllegalStateException.class, () -> world.advance(WorldAbi.SBG_SYSTEM_WATER, 20)).getMessage());
        assertTrue(heard.length() > 1, "the listener after the one that failed was cut short: " + heard);
        world.cleanup();
    }
}
