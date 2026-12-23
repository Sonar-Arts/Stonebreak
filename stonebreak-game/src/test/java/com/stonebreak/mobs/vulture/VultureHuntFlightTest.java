package com.stonebreak.mobs.vulture;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.weapon.FixedRolls;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.sheep.Sheep;
import com.stonebreak.mobs.vulture.VultureMind.State;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A whole hunt flown for real: a nest on a pillar over a flat meadow, a sheep below, and the bird's own
 * AI and physics run through the entity manager. The world is detached and has no clock, so it is
 * always hunting time.
 */
class VultureHuntFlightTest {

    private static final int GROUND = 63;
    private static final int HALF = 40;
    private static final int NEST_FLOOR = GROUND + 20;
    private static final float DT = 0.05f;

    private World world;
    private EntityManager entities;
    private DireVulture vulture;
    private final PillarNest nest = new PillarNest();

    /** Three by three on top of the pillar in the middle. */
    private static final class PillarNest implements VultureHome {
        private boolean stands = true;

        @Override
        public Vector3d perch() {
            return new Vector3d(0.5, NEST_FLOOR + 1, 0.5);
        }

        @Override
        public boolean stands() {
            return stands;
        }

        @Override
        public boolean contains(Vector3dc feet) {
            return Math.abs(feet.x() - 0.5) <= 1.5 && Math.abs(feet.z() - 0.5) <= 1.5
                    && feet.y() >= NEST_FLOOR && feet.y() < NEST_FLOOR + 3;
        }

        @Override
        public void birdDied(LivingEntity bird) {
        }
    }

    @BeforeEach
    void aNestOverAMeadow() {
        world = World.createDetached(new WorldConfiguration(), 7L);
        for (int x = -HALF; x <= HALF; x++) {
            for (int z = -HALF; z <= HALF; z++) {
                world.setBlockAt(x, GROUND, z, BlockType.GRASS);
            }
        }
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                for (int y = GROUND + 1; y <= NEST_FLOOR; y++) {
                    world.setBlockAt(x, y, z, BlockType.STONE);
                }
            }
        }
        entities = new EntityManager(world);
        world.setEntityManager(entities);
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

    private Sheep sheepAt(int x, int z) {
        Sheep sheep = new Sheep(world, new Vector3d(x + 0.5, GROUND + 1, z + 0.5));
        sheep.setPosition(x + 0.5, GROUND + 1 + sheep.getLegHeight(), z + 0.5);
        entities.addEntity(sheep);
        return sheep;
    }

    private State state() {
        return vulture.hunt().mind().state();
    }

    /** Runs the world until {@code done}, for at most {@code seconds}. */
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
    void preyThatFailsItsSaveIsLetGoSixBlocksAboveTheNest() {
        FixedRolls.install(1, false);
        Sheep sheep = sheepAt(20, 6);

        assertTrue(runUntil(sheep::isRiding, 120f), "never caught it; " + state() + " at " + vulture.getPosition());
        assertEquals(State.CARRY, state());
        assertTrue(runUntil(() -> !sheep.isRiding(), 90f), "never let it go; at " + vulture.getPosition());

        Vector3d perch = nest.perch();
        double feet = sheep.getY() - sheep.getLegHeight();
        assertEquals(VultureTuning.DROP_HEIGHT, feet - perch.y, 1.5, "height over the nest");
        assertTrue(Math.hypot(sheep.getX() - perch.x, sheep.getZ() - perch.z) <= 1.5, "not over the nest");
        assertEquals(State.RECOVER, state());
    }

    /** Farther off than it used to look at all, and brought all the way back. */
    @Test
    void preyFarFromTheNestIsFetchedToo() {
        FixedRolls.install(1, false);
        for (int x = HALF + 1; x <= 160; x++) {
            for (int z = -20; z <= 20; z++) {
                world.setBlockAt(x, GROUND, z, BlockType.GRASS);
            }
        }
        Sheep sheep = sheepAt(135, 0);
        assertTrue(runUntil(sheep::isRiding, 240f), "never caught it; " + state() + " at " + vulture.getPosition());
        assertTrue(sheep.getX() > 100, "caught at " + sheep.getPosition());
        assertTrue(runUntil(() -> !sheep.isRiding(), 90f), "never let it go; at " + vulture.getPosition());
        assertTrue(Math.hypot(sheep.getX() - 0.5, sheep.getZ() - 0.5) <= 1.5, "not over the nest");
    }

    @Test
    void preyThatSavesIsGrazedAndStaysOnTheGround() {
        FixedRolls.install(20, false);
        Sheep sheep = sheepAt(-18, 10);
        float whole = sheep.getHealth();

        assertTrue(runUntil(() -> sheep.getHealth() < whole, 120f), "never reached it; " + state());
        assertFalse(sheep.isRiding());
        assertEquals(whole - 4f, sheep.getHealth(), 1e-3f, "the most of a 1d4");
        assertEquals(State.RECOVER, state());
    }

    /** It never slides sideways or backwards through the air while its body turns to catch up. */
    @Test
    void itFliesTheWayItFaces() {
        FixedRolls.install(20, false);
        sheepAt(-18, 10);
        for (float t = 0f; t < 60f; t += DT) {
            entities.update(DT);
            Vector3f velocity = new Vector3f(vulture.getVelocity());
            velocity.y = 0f;
            if (velocity.length() > 1f) {
                double off = Math.toDegrees(velocity.angle(vulture.getForwardDirection()));
                assertTrue(off < 15.0, state() + " at " + t + " s: flies " + off + " degrees off its facing");
            }
        }
    }

    @Test
    void preyUnderARoofIsLeftAlone() {
        for (int x = -30; x <= -10; x++) {
            for (int z = -10; z <= 10; z++) {
                world.setBlockAt(x, GROUND + 4, z, BlockType.STONE);
                // A pen well inside the roof, or the sheep wanders out into the open and is fair game.
                boolean wall = x == -25 || x == -15 || z == -5 || z == 5;
                if (wall && x >= -25 && x <= -15 && z >= -5 && z <= 5) {
                    for (int y = GROUND + 1; y < GROUND + 4; y++) {
                        world.setBlockAt(x, y, z, BlockType.STONE);
                    }
                }
            }
        }
        sheepAt(-20, 0);
        assertFalse(runUntil(() -> state() == State.SWOOP, 25f));
        assertNotEquals(State.ROOST, state(), "it was out looking");
    }

    @Test
    void aVultureWhoseNestIsGoneLeavesTheWorld() {
        runUntil(() -> state() == State.SCOUT, 5f);
        nest.stands = false;
        assertTrue(runUntil(() -> vulture.getEntityHandle() == 0L, VultureTuning.LEAVE_MAX_SECONDS + 5f));
    }
}
