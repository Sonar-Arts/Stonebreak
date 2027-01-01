package com.stonebreak.mobs.entities;

import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * All entities of a world: when they come and go, who hears of it in which order, what may change in the middle of a tick, and who is found where. That
 * their lives are as before is for {@link LivingParityTest}; lifetimes and failing hosts are also in {@code living_test.cpp}.
 */
class EntityManagerTest {

    private World world;
    private EntityManager em;
    private final List<String> events = new ArrayList<>();

    @BeforeEach
    void setUp() {
        world = mock(World.class); // getBlockAt -> null: open air
        // Every cell known (open air everywhere), so entities simulate (EntityManager.canSimulate).
        when(world.isKnown(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyLong())).thenReturn(true);
        em = new EntityManager(world);
        when(world.getEntityManager()).thenReturn(em);
        em.addListener(new EntityManager.Listener() {
            @Override public void onEntityAdded(Entity e) { events.add("+" + e.getType()); }
            @Override public void onEntityRemoved(Entity e) { events.add("-" + e.getType()); }
        });
    }

    @AfterEach
    void tearDown() {
        em.cleanup();
    }

    private StubMob mob(EntityType type, float x, float z) {
        return new StubMob(type, new Vector3d(x, 64f, z), world);
    }

    @Test
    void additionsWaitForTheNextUpdateAndKeepTheirOrder() {
        StubMob cow = mob(EntityType.COW, 0, 0);
        StubMob goose = mob(EntityType.GOOSE, 1, 0);
        em.addEntity(cow);
        em.addEntity(goose);
        em.addEntity(cow); // twice: listed once
        assertTrue(em.getAllEntities().isEmpty(), "queued entities are not in the world yet");
        assertEquals(List.of(cow, goose), em.getAllEntitiesIncludingPending());
        assertNotEquals(0L, cow.getEntityHandle());

        em.update(0.05f);
        assertEquals(List.of(cow, goose), em.getAllEntities());
        assertEquals(List.of("+COW", "+GOOSE"), events);
        assertEquals(2, em.getEntityCount());
    }

    @Test
    void removalIsDeferredSoTheListCanBeWalked() {
        StubMob a = mob(EntityType.COW, 0, 0);
        StubMob b = mob(EntityType.SHEEP, 2, 0);
        StubMob c = mob(EntityType.CHICKEN, 4, 0);
        em.addEntity(a);
        em.addEntity(b);
        em.addEntity(c);
        em.update(0.05f);
        events.clear();

        for (Entity e : em.getAllEntities()) {
            if (e == b) em.removeEntity(e);
        }
        assertEquals(3, em.getAllEntities().size(), "still in the world until the update ends");
        em.update(0.05f);
        assertEquals(List.of(a, c), em.getAllEntities(), "order of the rest kept");
        assertEquals(List.of("-SHEEP"), events);
        assertEquals(0L, b.getEntityHandle(), "a removed entity holds no handle");

        // Dead entities leave in the same update.
        c.setAlive(false);
        em.update(0.05f);
        assertEquals(List.of(a), em.getAllEntities());
        assertEquals(List.of("-SHEEP", "-CHICKEN"), events);

        // A removed entity can come back.
        em.addEntity(b);
        em.update(0.05f);
        assertEquals(List.of(a, b), em.getAllEntities());
    }

    @Test
    void removingAQueuedEntityCancelsIt() {
        StubMob cow = mob(EntityType.COW, 0, 0);
        em.addEntity(cow);
        em.removeEntity(cow);
        em.update(0.05f);
        assertTrue(em.getAllEntities().isEmpty());
        assertTrue(events.isEmpty(), "never added, so never removed either");
        assertEquals(0L, cow.getEntityHandle());
    }

    @Test
    void queriesMatchTheJavaScansTheyReplaced() {
        Random random = new Random(7);
        EntityType[] types = {EntityType.COW, EntityType.SHEEP, EntityType.CHICKEN, EntityType.GOOSE};
        for (int i = 0; i < 120; i++) {
            StubMob m = mob(types[i % types.length], random.nextFloat() * 80 - 40, random.nextFloat() * 80 - 40);
            if (i % 9 == 0) m.setAlive(false); // dead this tick: still listed, never answered
            em.addEntity(m);
        }
        em.update(0.05f); // physics moves them; queries read positions as they are now
        for (Entity e : em.getAllEntities()) {
            if (random.nextInt(9) == 0) e.setAlive(false);
            e.setPosition(e.getX(), e.getY() + random.nextFloat(), e.getZ()); // moved since the last update: queries must see it
        }

        List<Entity> all = em.getAllEntities();
        for (int trial = 0; trial < 50; trial++) {
            Vector3d c = new Vector3d(random.nextFloat() * 80 - 40, 60 + random.nextFloat() * 8, random.nextFloat() * 80 - 40);
            float r = random.nextFloat() * 25;
            List<Entity> expected = new ArrayList<>();
            for (Entity e : all) {
                if (e.isAlive() && e.getPosition().distanceSquared(c) <= r * r) expected.add(e);
            }
            assertEquals(expected, em.getEntitiesInRange(c, r), "range " + trial);

            EntityType type = types[trial % types.length];
            Entity nearest = null;
            float best = Float.MAX_VALUE;
            for (Entity e : all) {
                if (e.isAlive() && e.getType() == type) {
                    float d = (float) e.getPosition().distance(c);
                    if (d < best) {
                        best = d;
                        nearest = e;
                    }
                }
            }
            assertSame(nearest, em.getNearestEntity(c, type), "nearest " + trial);
        }

        EntityType type = EntityType.SHEEP;
        assertEquals(all.stream().filter(e -> e.isAlive() && e.getType() == type).toList(), em.getEntitiesByType(type));
        assertEquals(all.stream().filter(Entity::isAlive).toList(), em.getLivingEntities());
    }

    @Test
    void cubeUnloadRemovesOnlyThatCubesLocalEntities() {
        // y 80: cube (0, 2, 0), with room for the fall the open-air mock world lets it start.
        StubMob inside = new StubMob(EntityType.COW, new Vector3d(3.5f, 80f, 31.99f), world);
        StubMob edge = mob(EntityType.COW, 32f, 4f);   // x == 32 belongs to the next cube
        StubMob shadow = mob(EntityType.COW, 5f, 5f);
        shadow.setNetworkShadow(true);
        StubMob player = new StubMob(EntityType.REMOTE_PLAYER, new Vector3d(6f, 64f, 6f), world);
        for (Entity e : List.of(inside, edge, shadow, player)) em.addEntity(e);
        em.update(0.05f);
        events.clear();

        em.removeEntitiesInCube(0, 2, 0);
        em.update(0.05f);
        assertEquals(List.of(edge, shadow, player), em.getAllEntities());
        assertEquals(List.of("-COW"), events);
    }

    @Test
    void cleanupDropsQueuedAndDeadEntitiesQuietly() {
        StubMob alive = mob(EntityType.COW, 0, 0);
        StubMob dead = mob(EntityType.COW, 1, 0);
        em.addEntity(alive);
        em.addEntity(dead);
        em.update(0.05f);
        dead.setAlive(false);
        StubMob queued = mob(EntityType.GOOSE, 2, 0);
        em.addEntity(queued);
        events.clear();

        em.cleanup();
        assertEquals(List.of(alive), em.getAllEntitiesIncludingPending());
        assertTrue(events.isEmpty());
        assertNull(em.getNearestEntity(new Vector3d(), EntityType.GOOSE));
    }

    /** Who leaves is told to everybody, also when a listener takes it out once more; and it may come back at once. */
    @Test
    void listenersMayChangeTheListWhileSomebodyLeaves() {
        StubMob a = mob(EntityType.COW, 0, 0), b = mob(EntityType.SHEEP, 9, 0);
        em.addEntity(a);
        em.addEntity(b);
        em.update(0.05f);
        events.clear();
        em.addListener(new EntityManager.Listener() {
            @Override public void onEntityRemoved(Entity e) {
                em.removeEntity(b);
                if (e == a) em.addEntity(a);
            }
        });
        em.removeEntity(a);
        b.setAlive(false);
        em.update(0.05f);
        assertEquals(List.of("-COW", "-SHEEP"), events);
        em.update(0.05f);
        assertEquals(List.of(a), em.getAllEntities());
    }

    /** What fails in somebody's tick, or around it, comes out of the update as it was thrown, and the next one goes on. */
    @Test
    void whatIsThrownInATickComesOutOfIt() {
        StubMob cow = mob(EntityType.COW, 0, 0);
        IllegalStateException own = new IllegalStateException("its own");
        boolean[] fails = {true};
        StubMob thinks = new StubMob(EntityType.COW, new Vector3d(9, 64, 0), world) {
            @Override protected void updateAI(float deltaTime) { if (fails[0]) throw own; }
        };
        em.addEntity(thinks);
        em.addEntity(cow);
        assertSame(own, assertThrows(IllegalStateException.class, () -> em.update(0.05f)));
        assertEquals(0f, cow.getAge(), "the rest waits for the next tick");
        fails[0] = false;
        em.update(0.05f);
        assertEquals(0.05f, cow.getAge());

        UnsupportedOperationException around = new UnsupportedOperationException("its world");
        when(world.getAnimatedBlockRegistry()).thenThrow(around); // asked before every step
        assertSame(around, assertThrows(UnsupportedOperationException.class, () -> em.update(0.05f)));
        assertSame(around, assertThrows(UnsupportedOperationException.class, () -> EntityWaterPhysics.submersion(cow)));
        org.mockito.Mockito.doReturn(null).when(world).getAnimatedBlockRegistry();
        em.update(0.05f);
    }

    /** Chunks are unpacked and spells cast while the world ticks: others add, take out and ask. */
    @Test
    void othersMayAddAndAskWhileItTicks() throws InterruptedException {
        List<Throwable> failed = java.util.Collections.synchronizedList(new ArrayList<>());
        List<StubMob> theirs = new ArrayList<>();
        for (int i = 0; i < 60; i++) theirs.add(mob(EntityType.COW, i * 3, 0));
        Thread other = new Thread(() -> {
            try {
                for (int round = 0; round < 20; round++) {
                    theirs.forEach(em::addEntity);
                    em.getAllEntitiesIncludingPending().forEach(Entity::getType);
                    em.getEntitiesInRange(new Vector3d(0, 64, 0), 50);
                    theirs.forEach(em::removeEntity);
                }
            } catch (Throwable t) {
                failed.add(t);
            }
        });
        other.start();
        while (other.isAlive()) em.update(0.01f);
        other.join();
        em.update(0.01f);
        assertEquals(List.of(), failed);
        assertTrue(em.getAllEntitiesIncludingPending().isEmpty());
    }

    /** A world nobody has any more takes its entities with it, here and in C++: also those nobody took out. */
    @Test
    void everybodyGoesWithTheirWorld() throws InterruptedException {
        List<Long> numbers = new ArrayList<>();
        live(numbers);
        for (int i = 0; i < 100 && numbers.stream().anyMatch(EntityHost::knows); i++) {
            System.gc();
            Thread.sleep(20);
        }
        assertEquals(List.of(), numbers.stream().filter(EntityHost::knows).toList());
    }

    private static void live(List<Long> numbers) {
        World own = World.createDetached(new com.stonebreak.world.operations.WorldConfiguration(), 5L);
        EntityManager all = new EntityManager(own);
        own.setEntityManager(all);
        for (int i = 0; i < 12; i++) {
            Entity e = i % 2 == 0 ? new StubMob(EntityType.COW, new Vector3d(i * 4, 64, 0), own) : new com.stonebreak.mobs.goblin.Goblin(own, new Vector3d(i * 4, 64, 0));
            numbers.add(e.who());
            all.addEntity(e);
            if (i == 8) all.update(0.05f); // the last ones never join
        }
        all.cleanup();
        own.cleanup();
    }
}
