package com.stonebreak.mobs.vulture;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.weapon.FixedRolls;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.StubMob;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A chick on its spot, pecking what is within its reach and nothing else. */
class ChickPeckBehaviorTest {

    private static final int GROUND = 63;
    private static final float DT = 0.05f;

    private World world;
    private EntityManager entities;
    private VultureChick chick;

    @BeforeEach
    void aChickOnTheGrass() {
        world = World.createDetached(new WorldConfiguration(), 7L);
        for (int x = -8; x <= 8; x++) {
            for (int z = -8; z <= 8; z++) {
                world.setBlockAt(x, GROUND, z, BlockType.GRASS);
            }
        }
        entities = new EntityManager(world);
        world.setEntityManager(entities);
        chick = new VultureChick(world, new Vector3d(0.5, GROUND + 1, 0.5));
        entities.addEntity(chick);
        FixedRolls.install(1, false);
    }

    @AfterEach
    void tearDown() {
        FixedRolls.restore();
        entities.cleanup();
        world.cleanup();
    }

    /** A cow with no mind of its own, so that it stays put. */
    private StubMob cowAt(double x) {
        StubMob cow = new StubMob(EntityType.COW, new Vector3d(x, GROUND + 1, 0.5), world);
        cow.setPosition(x, GROUND + 1 + cow.getLegHeight(), 0.5);
        entities.addEntity(cow);
        return cow;
    }

    private void run(float seconds) {
        for (float t = 0f; t < seconds; t += DT) {
            entities.update(DT);
        }
    }

    @Test
    void itPecksWhatIsInTheNestAtItsOwnPace() {
        StubMob cow = cowAt(1.9);
        float whole = cow.getHealth();
        run(VultureTuning.PECK_INTERVAL * 4f);
        float taken = whole - cow.getHealth();
        assertTrue(taken >= 2f && taken <= 5f, "one point a peck, one peck an interval, took " + taken);
    }

    @Test
    void itLeavesWhatIsOutsideTheNestAlone() {
        StubMob cow = cowAt(4.5);
        float whole = cow.getHealth();
        run(6f);
        assertEquals(whole, cow.getHealth());
    }

    @Test
    void itNeverLeavesItsSpot() {
        cowAt(1.2); // overlapping: the entity manager pushes the two apart
        run(6f);
        Vector3d position = chick.getPosition();
        assertEquals(0.5, position.x, 0.3);
        assertEquals(0.5, position.z, 0.3);
    }

    @Test
    void itSleepsWhileItsParentIsHomeAndWakesForWhatGetsIn() {
        world.setWorldTicksSource(() -> com.stonebreak.world.TimeOfDay.MIDNIGHT);
        run(1f);
        assertEquals(com.stonebreak.mobs.entities.ai.MobBehaviorState.SLEEPING, chick.getAI().getCurrentState());
        StubMob cow = cowAt(1.9);
        float whole = cow.getHealth();
        run(VultureTuning.PECK_INTERVAL * 2f);
        assertTrue(cow.getHealth() < whole, "slept through it");
    }

    @Test
    void itIsAwakeInTheHuntingHours() {
        world.setWorldTicksSource(() -> com.stonebreak.world.TimeOfDay.NOON);
        run(1f);
        assertEquals(com.stonebreak.mobs.entities.ai.MobBehaviorState.IDLE, chick.getAI().getCurrentState());
    }
}
