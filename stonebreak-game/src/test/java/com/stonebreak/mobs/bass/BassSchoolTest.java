package com.stonebreak.mobs.bass;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.mobs.entities.ai.behavior.PlayerLocator;
import com.stonebreak.vehicles.Dinghy;
import com.stonebreak.vehicles.OarInput;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Schools of bass in a lake with a sloping bed and an island, through their own AI and physics. */
class BassSchoolTest {

    private static final int SURFACE = 70;
    private static final int RADIUS = 22;
    private static final float DT = 0.05f;

    private World world;
    private EntityManager entities;
    private Vector3d player;
    private boolean playerInWater;

    private final PlayerLocator locator = new PlayerLocator() {
        @Override
        public Vector3d nearestPlayer(Vector3dc from, Vector3d out) {
            return player == null ? null : out.set(player);
        }

        @Override
        public boolean isInWater(int id) {
            return playerInWater;
        }
    };

    /** Round, four deep in the middle and one at the edge, with a rock standing in it. */
    @BeforeEach
    void aLake() {
        world = World.createDetached(new WorldConfiguration(), 7L);
        for (int x = -RADIUS - 2; x <= RADIUS + 2; x++) {
            for (int z = -RADIUS - 2; z <= RADIUS + 2; z++) {
                double out = Math.hypot(x, z);
                boolean land = out > RADIUS || Math.hypot(x - 8, z) < 3;
                int depth = land ? 0 : (int) Math.min(4, 1 + (RADIUS - out) / 4);
                for (int y = SURFACE - 6; y < SURFACE; y++) {
                    world.setBlockAt(x, y, z, y >= SURFACE - depth ? BlockType.WATER : BlockType.STONE);
                }
            }
        }
        entities = new EntityManager(world);
        world.setEntityManager(entities);
        world.setPlayerLocator(locator);
    }

    @AfterEach
    void tearDown() {
        entities.cleanup();
        world.cleanup();
    }

    private List<Bass> school(int count) {
        List<Entity> school = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Bass fish = new Bass(world, new Vector3d(i * 0.8 - 5, SURFACE - 2, i * 0.3));
            entities.addEntity(fish);
            school.add(fish);
        }
        school.get(0).onSpawnedWithGroup(school);
        return school.stream().map(Bass.class::cast).toList();
    }

    private void run(float seconds, Runnable check) {
        for (float t = 0f; t < seconds; t += DT) {
            entities.update(DT);
            check.run();
        }
    }

    private void assertInWater(List<Bass> fish) {
        for (Bass bass : fish) {
            Vector3d at = bass.middle();
            assertTrue(world.isWaterSourceAt((long) Math.floor(at.x), (long) Math.floor(at.y), (long) Math.floor(at.z)),
                    "out of the water at " + at);
            assertTrue(bass.getY() + bass.getHeight() <= SURFACE - 0.1, "its back is out of the water at " + at);
        }
    }

    private static double spread(List<Bass> fish) {
        double widest = 0;
        for (Bass a : fish) {
            for (Bass b : fish) {
                widest = Math.max(widest, a.getPosition().distance(b.getPosition()));
            }
        }
        return widest;
    }

    private static double nearest(List<Bass> fish, Vector3dc point) {
        return fish.stream().mapToDouble(f -> f.getPosition().distance(point)).min().orElseThrow();
    }

    @Test
    void aSchoolRoamsTogetherAndNeverLeavesTheWater() {
        List<Bass> fish = school(4);
        Vector3d start = fish.get(0).getPosition();
        double[] furthest = {0};
        double[] spread = {0};
        boolean[] rested = {false};
        run(180f, () -> {
            assertInWater(fish);
            furthest[0] = Math.max(furthest[0], fish.get(0).getPosition().distance(start));
            spread[0] = Math.max(spread[0], spread(fish));
            rested[0] |= fish.get(0).getAI().getCurrentState() == MobBehaviorState.IDLE;
        });
        assertTrue(furthest[0] > 5, "they go places, went " + furthest[0]);
        assertTrue(spread[0] < 7, "they keep together, spread " + spread[0]);
        assertTrue(rested[0], "they rest now and then");
    }

    @Test
    void someoneStandingInTheWaterDrivesThemAllAwayFasterThanAPlayerSwims() {
        List<Bass> fish = school(4);
        run(2f, () -> { });
        player = fish.get(3).getPosition().add(2, 0, 0);
        playerInWater = true;
        double[] fastest = {0};
        run(4f, () -> {
            assertInWater(fish);
            for (Bass bass : fish) {
                fastest[0] = Math.max(fastest[0], Math.hypot(bass.getVelocity().x, bass.getVelocity().z));
            }
        });
        assertTrue(nearest(fish, player) > WaterDisturbance.RADIUS, "nearest is " + nearest(fish, player));
        assertTrue(fastest[0] > 5.5, "bolted at " + fastest[0]);
        assertTrue(spread(fish) < 7, "still a school, spread " + spread(fish));

        player = null;
        run(4f, () -> { });
        assertFalse(fish.get(0).school().alarmed(), "calm again in quiet water");
    }

    /** A river five wide winding through rock: whoever flees along it is soon out of the others' sight. */
    @Test
    void aSchoolChasedDownAWindingRiverStaysTogether() {
        world.cleanup();
        world = World.createDetached(new WorldConfiguration(), 7L);
        for (int x = -4; x <= 80; x++) {
            int middle = (int) Math.round(7 * Math.sin(x / 5.0));
            for (int z = -14; z <= 14; z++) {
                for (int y = SURFACE - 6; y < SURFACE; y++) {
                    boolean river = x > -4 && x < 80 && Math.abs(z - middle) <= 2 && y >= SURFACE - 4;
                    world.setBlockAt(x, y, z, river ? BlockType.WATER : BlockType.STONE);
                }
            }
        }
        entities = new EntityManager(world);
        world.setEntityManager(entities);
        world.setPlayerLocator(locator);
        List<Entity> group = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Bass fish = new Bass(world, new Vector3d(4 + i * 0.7, SURFACE - 3, 5));
            entities.addEntity(fish);
            group.add(fish);
        }
        group.get(0).onSpawnedWithGroup(group);
        List<Bass> fish = group.stream().map(Bass.class::cast).toList();
        run(1f, () -> { });

        playerInWater = true;
        double[] widest = {0};
        double[] x = {0};
        run(12f, () -> {
            x[0] += 3 * DT; // a sprinting swimmer after them, down the middle
            player = new Vector3d(x[0], SURFACE - 2, 7 * Math.sin(x[0] / 5.0));
            assertInWater(fish);
            widest[0] = Math.max(widest[0], spread(fish));
        });
        assertTrue(widest[0] < 9, "strung out over " + widest[0]);
        assertTrue(nearest(fish, player) > 4, "never caught, nearest " + nearest(fish, player));
        player = null;
        run(6f, () -> assertInWater(fish));
        assertEquals(4, fish.get(0).school().size());
        assertTrue(spread(fish) < 5, "closed up again, spread " + spread(fish));
    }

    /** The player drops in right on top of them, with the rock behind them: they get round it and away. */
    @Test
    void caughtAgainstARockTheyFindTheWayOut() {
        List<Bass> fish = school(3);
        for (int i = 0; i < 3; i++) {
            fish.get(i).setPosition(new Vector3d(4.6, SURFACE - 1.8, -0.6 + i * 0.7));
        }
        player = new Vector3d(3, SURFACE - 1.5, 0.2);
        playerInWater = true;
        run(4f, () -> assertInWater(fish));
        assertTrue(nearest(fish, player) > WaterDisturbance.RADIUS, "nearest is " + nearest(fish, player));
        assertTrue(spread(fish) < 7, "still a school, spread " + spread(fish));
    }

    @Test
    void someoneOnTheBankDoesNotBotherThem() {
        List<Bass> fish = school(3);
        run(1f, () -> { });
        player = fish.get(0).getPosition().add(1, 2, 0);
        playerInWater = false;
        run(2f, () -> assertFalse(fish.get(0).school().alarmed()));
    }

    @Test
    void aBoatScaresThemOnlyWhileItIsRowed() {
        List<Bass> fish = school(2);
        run(1f, () -> { });
        Vector3d at = fish.get(0).getPosition().add(4, 0, 0);
        Dinghy boat = new Dinghy(world, new Vector3d(at.x, SURFACE - 0.3, at.z), 0f);
        entities.addEntity(boat);
        boat.boardPlayer(1);
        run(1f, () -> assertFalse(fish.get(0).school().alarmed(), "a boat lying still"));
        boolean[] scared = {false};
        double[] z = {at.z};
        run(1f, () -> {
            z[0] += 2 * DT;
            boat.applyDriverMove(at.x, SURFACE - 0.3, z[0], 0f, OarInput.IDLE);
            scared[0] |= fish.get(0).school().alarmed();
        });
        assertTrue(scared[0], "a boat under way");
        assertTrue(boat.isSeatFree(Dinghy.PASSENGER_SEAT), "no fish climbs aboard");
    }

    @Test
    void aBigGroupSplitsAndALonerFindsCompany() {
        List<Bass> fish = school(6);
        assertEquals(4, fish.get(0).school().size());
        assertEquals(2, fish.get(5).school().size());

        fish.get(4).setAlive(false);
        fish.get(0).setAlive(false);
        run(6f, () -> { });
        assertEquals(4, fish.get(5).school().size(), "the one left alone joined the three");
        assertTrue(fish.get(1).school() == fish.get(5).school());
    }

    @Test
    void outOfTheWaterItFlopsAndSuffocates() {
        Bass fish = new Bass(world, new Vector3d(RADIUS + 1.5, SURFACE, 0.5), new BassSize(0.5f));
        entities.addEntity(fish);
        run(5f, () -> { });
        assertTrue(fish.isAlive() && fish.getHealth() == fish.getMaxHealth());
        fish.setPosition(new Vector3d(9.5, SURFACE, 0.5)); // the rock
        float[] left = {40f};
        while (fish.isAlive() && !fish.isSwimming() && left[0] > 0f) {
            entities.update(DT);
            left[0] -= DT;
        }
        assertTrue(!fish.isAlive() || fish.isSwimming(), "dead, or flopped back in");
        assertNotNull(fish.getDrops()[0]);
    }
}
