package com.stonebreak.mobs.vulture;

import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.StubMob;
import com.stonebreak.mobs.entities.ai.behavior.PlayerLocator;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Whom the birds see as food, and which of them they go for. */
class PreyFinderTest {

    private static final Vector3dc SKY = new Vector3d(0, 40, 0);

    private static Prey choose(EntityType lastKind, long seed, Prey... candidates) {
        return PreyFinder.choose(List.of(candidates), SKY, lastKind, new Random(seed), prey -> true);
    }

    @Test
    void playersGoblinsAndAnimalsAreFoodAndVulturesAreNot() {
        List<Entity> about = new ArrayList<>();
        for (EntityType type : List.of(EntityType.GOBLIN, EntityType.COW, EntityType.SHEEP, EntityType.CHICKEN,
                EntityType.GOOSE, EntityType.VESTIGE, EntityType.DIRE_VULTURE, EntityType.DIRE_VULTURE_CHICK)) {
            about.add(new StubMob(type));
        }
        EntityManager entities = mock(EntityManager.class);
        when(entities.getEntitiesInRange(any(), anyDouble())).thenReturn(about);
        World world = mock(World.class);
        when(world.getEntityManager()).thenReturn(entities);

        Set<EntityType> found = new PreyFinder().around(world, onePlayer(), SKY, 100f).stream()
                .map(Prey::kind).collect(Collectors.toSet());

        assertEquals(Set.of(EntityType.REMOTE_PLAYER, EntityType.GOBLIN, EntityType.COW, EntityType.SHEEP,
                EntityType.CHICKEN, EntityType.GOOSE), found);
    }

    private static PlayerLocator onePlayer() {
        return new PlayerLocator() {
            @Override
            public Vector3d nearestPlayer(Vector3dc from, Vector3d out) {
                return out.set(5, 0, 5);
            }

            @Override
            public void forEachPlayer(Vector3dc from, float radius, Consumer<SensedPlayer> sink) {
                sink.accept(new SensedPlayer(3, new Vector3d(5, 0, 5), 0f, false, 0f));
            }
        };
    }

    @Test
    void theSameCreatureFoundTwiceIsTheSamePrey() {
        StubMob cow = new StubMob(EntityType.COW);
        assertEquals(new MobPrey(cow, null), new MobPrey(cow, null));
        assertEquals(new PlayerPrey(onePlayer(), 3), new PlayerPrey(onePlayer(), 3));
        assertTrue(!new MobPrey(cow, null).equals(new MobPrey(new StubMob(EntityType.COW), null)));
    }

    @Test
    void preyMuchNearerIsAlwaysTakenFirst() {
        Prey near = new FakePrey(EntityType.COW, 10, 0, 0);
        Prey far = new FakePrey(EntityType.SHEEP, 100, 0, 0);
        for (long seed = 0; seed < 50; seed++) {
            assertSame(near, choose(null, seed, far, near));
        }
    }

    @Test
    void itPrefersAChangeFromWhatItHuntedLast() {
        Prey cow = new FakePrey(EntityType.COW, 10, 0, 0);
        Prey sheep = new FakePrey(EntityType.SHEEP, 12, 0, 0);
        for (long seed = 0; seed < 50; seed++) {
            assertSame(sheep, choose(EntityType.COW, seed, cow, sheep));
        }
        assertSame(cow, choose(EntityType.COW, 1, cow), "but it takes what there is");
    }

    @Test
    void whatIsNotFairPreyIsPassedOver() {
        Prey near = new FakePrey(EntityType.COW, 10, 0, 0);
        Prey far = new FakePrey(EntityType.SHEEP, 100, 0, 0);
        assertSame(far, PreyFinder.choose(List.of(near, far), SKY, null, new Random(1), prey -> prey != near));
        assertNull(PreyFinder.choose(List.of(near, far), SKY, null, new Random(1), prey -> false));
    }

    @Test
    void aChickPecksTheNearestInTheNestAndNobodyOutsideIt() {
        MakeshiftHome nest = new MakeshiftHome(new Vector3d(0, 64, 0));
        Vector3d chick = new Vector3d(0.5, 64, 0);
        Prey beside = new FakePrey(EntityType.GOBLIN, 0, 64, 0);
        Prey across = new FakePrey(EntityType.SHEEP, -1, 64, 0);
        Prey outside = new FakePrey(EntityType.SHEEP, 1.8, 64, 0);
        Prey below = new FakePrey(EntityType.SHEEP, 0.4, 60, 0);

        assertSame(beside, PreyFinder.nearestInNest(List.of(outside, across, below, beside), nest, chick));
        assertSame(across, PreyFinder.nearestInNest(List.of(outside, below, across), nest, chick));
        assertNull(PreyFinder.nearestInNest(List.of(outside, below), nest, chick));
    }
}
