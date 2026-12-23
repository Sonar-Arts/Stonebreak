package com.stonebreak.mobs.vulture;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.weapon.FixedRolls;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.mobs.entities.ai.behavior.PlayerLocator;
import com.stonebreak.mobs.vulture.VultureMind.State;
import com.stonebreak.vehicles.Rideable;
import com.stonebreak.world.TimeOfDay;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Set;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A vulture at home outside its hunting hours, on a nest in the middle of a mesa twenty blocks over a
 * meadow, and one player who comes up onto the mesa. Its own AI and physics, through the entity manager.
 */
class VultureGuardTest {

    private static final int GROUND = 63;
    private static final int MEADOW = 80;
    private static final int MESA = 12;
    private static final int TOP = GROUND + 20;
    private static final float DT = 0.05f;

    private World world;
    private EntityManager entities;
    private DireVulture vulture;
    private final Intruder player = new Intruder();
    private long clock = TimeOfDay.MIDNIGHT;

    /** The nest in the middle of the mesa top. */
    private static final class MesaNest implements VultureHome {
        @Override
        public Vector3d perch() {
            return new Vector3d(0.5, TOP + 1, 0.5);
        }

        @Override
        public boolean stands() {
            return true;
        }

        @Override
        public boolean contains(Vector3dc feet) {
            return Math.abs(feet.x() - 0.5) <= 1.5 && Math.abs(feet.z() - 0.5) <= 1.5
                    && feet.y() >= TOP && feet.y() < TOP + 3;
        }

        @Override
        public void birdDied(LivingEntity bird) {
        }
    }

    /** The one player: stands where put, or hangs from whoever holds them. */
    private static final class Intruder implements PlayerLocator {
        private static final int ID = 5;
        private final Vector3d feet = new Vector3d(0.5, TOP + 1, 200.5); // far off
        private Rideable captor;
        private boolean saves;
        private int hits;
        /** Where they were let go, or null. */
        private Vector3d droppedAt;

        @Override
        public Vector3d nearestPlayer(Vector3dc from, Vector3d out) {
            return playerPosition(ID, from, out);
        }

        @Override
        public void forEachPlayer(Vector3dc from, float radius, java.util.function.Consumer<SensedPlayer> sink) {
            Vector3d at = playerPosition(ID, from, new Vector3d());
            if (at.distance(from) <= radius) {
                sink.accept(new SensedPlayer(ID, at, 0f, false, 0f));
            }
        }

        @Override
        public Vector3d playerPosition(int id, Vector3dc from, Vector3d out) {
            return captor != null ? captor.seatPosition(0, out) : out.set(feet);
        }

        @Override
        public boolean canSeizePlayer(int id) {
            return captor == null;
        }

        @Override
        public boolean playerSaves(int id, int dc) {
            return saves;
        }

        @Override
        public boolean hurtPlayer(int id, Vector3dc from, float amount, float knockback) {
            hits++;
            return true;
        }

        @Override
        public boolean seizePlayer(int id, Rideable by) {
            if (!canSeizePlayer(id)) {
                return false;
            }
            captor = by;
            return true;
        }

        @Override
        public boolean holdsPlayer(int id, Rideable by) {
            return captor == by;
        }

        @Override
        public void releasePlayer(int id, Rideable by) {
            if (holdsPlayer(id, by)) {
                droppedAt = by.seatPosition(0, new Vector3d());
                feet.set(droppedAt);
                captor = null;
            }
        }

        void standAt(double x, double z) {
            feet.set(x, TOP + 1, z);
        }
    }

    @BeforeEach
    void aNestOnAMesa() {
        world = World.createDetached(new WorldConfiguration(), 7L);
        for (int x = -MEADOW; x <= MEADOW; x++) {
            for (int z = -MEADOW; z <= MEADOW; z++) {
                world.setBlockAt(x, GROUND, z, BlockType.GRASS);
            }
        }
        for (int x = -MESA; x <= MESA; x++) {
            for (int z = -MESA; z <= MESA; z++) {
                for (int y = GROUND + 1; y <= TOP; y++) {
                    world.setBlockAt(x, y, z, BlockType.STONE);
                }
            }
        }
        world.setWorldTicksSource(() -> clock);
        world.setPlayerLocator(player);
        entities = new EntityManager(world);
        world.setEntityManager(entities);
        MesaNest nest = new MesaNest();
        vulture = new DireVulture(world, nest.perch());
        vulture.setHome(nest);
        entities.addEntity(vulture);
    }

    @AfterEach
    void tearDown() {
        FixedRolls.restore();
        entities.cleanup();
        world.cleanup();
    }

    private State state() {
        return vulture.hunt().mind().state();
    }

    private MobBehaviorState looks() {
        return vulture.getAI().getCurrentState();
    }

    private boolean runUntil(BooleanSupplier done, float seconds) {
        for (float t = 0f; t < seconds; t += DT) {
            if (done.getAsBoolean()) {
                return true;
            }
            entities.update(DT);
        }
        return done.getAsBoolean();
    }

    @Test
    void itWalksItsRoundsOfTheNestOnFoot() {
        Set<MobBehaviorState> seen = EnumSet.noneOf(MobBehaviorState.class);
        Vector3d perch = vulture.den().perch();
        double walked = 0.0;
        Vector3d last = vulture.getPosition();
        for (float t = 0f; t < 40f; t += DT) {
            entities.update(DT);
            seen.add(looks());
            Vector3d now = vulture.getPosition();
            walked += Math.hypot(now.x - last.x, now.z - last.z);
            last = now;
            assertEquals(State.ROOST, state());
            assertTrue(Math.hypot(now.x - perch.x, now.z - perch.z) <= 1.2, "off its nest at " + now);
        }
        assertTrue(walked >= 2.0, "walked only " + walked);
        assertTrue(seen.contains(MobBehaviorState.WANDERING), "never walked: " + seen);
        assertTrue(seen.contains(MobBehaviorState.IDLE), "never stopped: " + seen);
        assertFalse(seen.contains(MobBehaviorState.FLYING), "it flew: " + seen);
    }

    @Test
    void aPlayerWhoComesNearIsWarnedAndBackingOffCalmsIt() {
        runUntil(() -> false, 2f);
        player.standAt(9.5, 0.5);
        assertTrue(runUntil(() -> state() == State.WARN, 1f), "no warning; " + state());
        assertTrue(runUntil(() -> looks() == MobBehaviorState.THREAT, 0.5f), "no display: " + looks());
        runUntil(() -> false, VultureTuning.WARN_SECONDS * 0.6f);
        player.standAt(30.5, 0.5); // down off the mesa, far enough
        assertTrue(runUntil(() -> state() == State.ROOST, 1f), "never calmed; " + state());
        runUntil(() -> false, VultureTuning.WARN_SECONDS * 2f);
        assertEquals(State.ROOST, state(), "it went after a player who left");
        assertEquals(0, player.hits);
    }

    @Test
    void comingCloseIsAttackedAtOnce() {
        runUntil(() -> false, 1f);
        player.standAt(3.5, 0.5);
        assertTrue(runUntil(() -> state() == State.STALK, 1f), "it held off; " + state());
    }

    @Test
    void aPlayerWhoIgnoresTheWarningIsCarriedOffThePeakAndDropped() {
        FixedRolls.install(1, false);
        runUntil(() -> false, 1f);
        player.standAt(8.5, 4.5);
        assertTrue(runUntil(() -> state() == State.WARN, 1f));
        assertTrue(runUntil(() -> state() == State.STALK, VultureTuning.WARN_SECONDS + 0.5f), "warned for ever");
        assertTrue(runUntil(() -> player.captor != null, 60f), "never took them; " + state() + " at " + vulture.getPosition());
        assertTrue(runUntil(() -> player.droppedAt != null, 40f), "never dropped them; at " + vulture.getPosition());

        Vector3d drop = player.droppedAt;
        double out = Math.max(Math.abs(drop.x - 0.5), Math.abs(drop.z - 0.5));
        assertTrue(out > MESA + 1, "let go over the mesa at " + drop);
        assertTrue(drop.y >= TOP, "let go low, at " + drop);
        assertEquals(State.RECOVER, state());
        assertFalse(vulture.hunt().mind().guarding(), "still after them");
    }

    @Test
    void aDodgedDiveIsTriedAgainWhileTheyStay() {
        FixedRolls.install(20, false);
        player.saves = true;
        runUntil(() -> false, 1f);
        player.standAt(3.5, 3.5);
        assertTrue(runUntil(() -> player.hits >= 2, 90f), "came only " + player.hits + " times; " + state());
        assertEquals(null, player.captor);
    }

    /** Shot from out on the meadow, past anything it would warn off. */
    @Test
    void whoeverHurtsAChickIsTakenFromFarOffAndDroppedFarFromTheNest() {
        FixedRolls.install(1, false);
        runUntil(() -> false, 1f);
        player.feet.set(40.5, GROUND + 1, 0.5);
        runUntil(() -> false, 2f);
        assertEquals(State.ROOST, state(), "too far off to mind");

        vulture.avenge(Intruder.ID);
        assertTrue(runUntil(() -> player.captor != null, 60f), "never took them; " + state() + " at " + vulture.getPosition());
        assertTrue(runUntil(() -> player.droppedAt != null, 60f), "never dropped them; at " + vulture.getPosition());

        Vector3d drop = player.droppedAt;
        assertTrue(Math.hypot(drop.x - 0.5, drop.z - 0.5) >= VultureTuning.AVENGE_RANGE - 2, "let go near by, at " + drop);
        assertTrue(drop.y >= TOP, "let go low, at " + drop);
        assertFalse(vulture.hunt().mind().guarding(), "still after them");
    }

    @Test
    void hidingUnderARoofOnlyPutsItOff() {
        FixedRolls.install(1, false);
        clock = TimeOfDay.NOON;
        for (int x = 25; x <= 35; x++) {
            for (int z = -5; z <= 5; z++) {
                world.setBlockAt(x, GROUND + 4, z, BlockType.STONE);
            }
        }
        player.feet.set(30.5, GROUND + 1, 0.5);
        vulture.avenge(Intruder.ID);
        assertFalse(runUntil(() -> player.captor != null, VultureTuning.STALK_MAX_SECONDS + 20f), "through a roof");
        assertTrue(vulture.hunt().mind().avenging(), "it gave up; " + state());
        player.feet.set(30.5, GROUND + 1, 20.5);
        assertTrue(runUntil(() -> player.captor != null, 40f), "never took them; " + state() + " at " + vulture.getPosition());
    }

    @Test
    void anAnimalOnItsWayHomeIsDroppedForWhoeverHurtAChick() {
        FixedRolls.install(1, false);
        clock = TimeOfDay.NOON;
        com.stonebreak.mobs.sheep.Sheep sheep = new com.stonebreak.mobs.sheep.Sheep(world, new Vector3d(24.5, GROUND + 1, 6.5));
        sheep.setPosition(24.5, GROUND + 1 + sheep.getLegHeight(), 6.5);
        entities.addEntity(sheep);
        assertTrue(runUntil(sheep::isRiding, 120f), "never caught it; " + state());
        player.feet.set(30.5, GROUND + 1, 0.5);
        vulture.avenge(Intruder.ID);
        assertFalse(sheep.isRiding());
        assertEquals(State.STALK, state());
        assertTrue(runUntil(() -> player.captor != null, 60f), "never took them; " + state());
    }
}
