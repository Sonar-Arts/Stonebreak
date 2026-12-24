package com.stonebreak.network.client.handlers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.stonebreak.core.Game;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.mobs.sheep.Sheep;
import com.stonebreak.network.EntityStream;
import com.stonebreak.world.World;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

/**
 * Regression tests for the buffered-spawn edges from issue #375: anim/variant packets that
 * arrive while their spawn sits in {@code pendingSpawns} must survive the drain, and a
 * mid-drain world swap must not lose a buffered record or its queued state.
 */
class ClientEntityHandlerTest {

    private static void spawnSheep(EntityStream.Sender server, int netId) {
        server.spawn(netId, EntityType.SHEEP, 1, 2, 3, "default");
    }

    @Test
    void animAndVariantForBufferedSpawnAreAppliedOnDrain() {
        World world = mock(World.class);
        EntityManager em = mock(EntityManager.class);
        try (MockedStatic<Game> game = mockStatic(Game.class)) {
            game.when(Game::getWorld).thenReturn(world);
            game.when(Game::getEntityManager).thenReturn(em);
            ClientEntityHandler handler = new ClientEntityHandler();
            EntityStream.Sender server = new EntityStream.Sender(handler::receive);

            game.when(Game::isClientWorldReady).thenReturn(false);
            spawnSheep(server, 7);
            assertEquals(0, handler.trackedShadowCount());

            // Both packets arrive while the spawn is still buffered — neither may be dropped.
            server.anim(7, "Grazing");
            server.variant(7, "Sheared");

            game.when(Game::isClientWorldReady).thenReturn(true);
            handler.tick();
            ArgumentCaptor<Entity> added = ArgumentCaptor.forClass(Entity.class);
            verify(em).addEntity(added.capture());
            Sheep shadow = assertInstanceOf(Sheep.class, added.getValue());
            assertEquals(MobBehaviorState.GRAZING, shadow.getAI().getCurrentState());
            assertEquals("Sheared", shadow.getTextureVariant());
        }
    }

    /**
     * The world-build thread can flip readiness between ANY two reads the drain makes, so
     * every flip point is tried: the drain must never throw, never lose a record, and never
     * lose a record's queued anim — the remainder drains on a later tick.
     */
    @Test
    void aWorldSwapAtAnyPointOfTheDrainLosesNothing() {
        for (int readyReads = 1; readyReads <= 6; readyReads++) {
            World world = mock(World.class);
            EntityManager em = mock(EntityManager.class);
            try (MockedStatic<Game> game = mockStatic(Game.class)) {
                game.when(Game::getWorld).thenReturn(world);
                game.when(Game::getEntityManager).thenReturn(em);
                ClientEntityHandler handler = new ClientEntityHandler();
                EntityStream.Sender server = new EntityStream.Sender(handler::receive);

                game.when(Game::isClientWorldReady).thenReturn(false);
                spawnSheep(server, 1);
                spawnSheep(server, 2);
                spawnSheep(server, 3);
                server.anim(3, "Grazing");

                // Ready for the first readyReads reads of this tick, then the world swaps.
                int[] reads = {0};
                int limit = readyReads;
                game.when(Game::isClientWorldReady).thenAnswer(inv -> reads[0]++ < limit);
                handler.tick();

                // The swap completes; whatever is still buffered drains with its state.
                game.when(Game::isClientWorldReady).thenReturn(true);
                handler.tick();
                ArgumentCaptor<Entity> added = ArgumentCaptor.forClass(Entity.class);
                verify(em, times(3)).addEntity(added.capture());
                assertEquals(3, handler.trackedShadowCount(), "flip after read " + readyReads);
                Sheep third = assertInstanceOf(Sheep.class, added.getAllValues().get(2));
                assertEquals(MobBehaviorState.GRAZING, third.getAI().getCurrentState(),
                        "flip after read " + readyReads);
            }
        }
    }

    @Test
    void despawnDropsAStillBufferedSpawn() {
        World world = mock(World.class);
        EntityManager em = mock(EntityManager.class);
        try (MockedStatic<Game> game = mockStatic(Game.class)) {
            game.when(Game::getWorld).thenReturn(world);
            game.when(Game::getEntityManager).thenReturn(em);
            ClientEntityHandler handler = new ClientEntityHandler();
            EntityStream.Sender server = new EntityStream.Sender(handler::receive);

            game.when(Game::isClientWorldReady).thenReturn(false);
            spawnSheep(server, 5);
            server.despawn(5);

            game.when(Game::isClientWorldReady).thenReturn(true);
            handler.tick();
            verify(em, never()).addEntity(any());
            assertEquals(0, handler.trackedShadowCount());
        }
    }

    @Test
    void duplicateBufferedSpawnForwardsQueuedStateToTheLiveShadow() {
        World world = mock(World.class);
        EntityManager em = mock(EntityManager.class);
        try (MockedStatic<Game> game = mockStatic(Game.class)) {
            game.when(Game::getWorld).thenReturn(world);
            game.when(Game::getEntityManager).thenReturn(em);
            ClientEntityHandler handler = new ClientEntityHandler();
            EntityStream.Sender server = new EntityStream.Sender(handler::receive);

            game.when(Game::isClientWorldReady).thenReturn(false);
            spawnSheep(server, 9);
            server.anim(9, "Grazing");

            // Before the waiting spawn drains, a duplicate arrives (a resync) while the world is
            // ready and creates the shadow directly — with the queued anim, and only once.
            game.when(Game::isClientWorldReady).thenReturn(true);
            server.resync();
            handler.tick();

            verify(em, times(1)).addEntity(any());
            ArgumentCaptor<Entity> added = ArgumentCaptor.forClass(Entity.class);
            verify(em).addEntity(added.capture());
            Sheep shadow = assertInstanceOf(Sheep.class, added.getValue());
            assertEquals(MobBehaviorState.GRAZING, shadow.getAI().getCurrentState());
        }
    }
}
