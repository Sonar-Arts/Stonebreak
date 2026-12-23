package com.stonebreak.mobs.vulture;

import com.stonebreak.items.weapon.FixedRolls;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.StubMob;
import com.stonebreak.mobs.entities.ai.behavior.PlayerLocator;
import com.stonebreak.vehicles.Rideable;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** What the talons and beaks do to prey, and that nobody is left hanging when a vulture is gone. */
class TalonsTest {

    private static final int PLAYER = 3;
    private static final Vector3dc ABOVE = new Vector3d(0, 66, 0);

    private final Holder players = new Holder();
    private final World world = mock(World.class);
    private DireVulture vulture;

    /** A server's roster of one, as far as holding goes. */
    private static final class Holder implements PlayerLocator {
        private Rideable captor;

        @Override
        public Vector3d nearestPlayer(Vector3dc from, Vector3d out) {
            return out.set(0, 64, 0);
        }

        @Override
        public boolean canSeizePlayer(int id) {
            return id == PLAYER && captor == null;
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
            return id == PLAYER && captor == by;
        }

        @Override
        public void releasePlayer(int id, Rideable by) {
            if (holdsPlayer(id, by)) {
                captor = null;
            }
        }
    }

    @BeforeEach
    void aVulture() {
        when(world.getPlayerLocator()).thenReturn(players);
        vulture = new DireVulture(world, new Vector3d(ABOVE));
    }

    @AfterEach
    void realDice() {
        FixedRolls.restore();
    }

    private void holdThePlayer() {
        assertTrue(new PlayerPrey(players, PLAYER).seize(vulture));
        assertEquals(PLAYER, vulture.heldPlayer());
        assertTrue(players.holdsPlayer(PLAYER, vulture));
    }

    @Test
    void aMobSavesOnAD20PlusItsDexterity() {
        MobPrey cow = new MobPrey(new StubMob(EntityType.COW), null);
        FixedRolls.install(20, false);
        assertTrue(cow.saves(VultureTuning.GRAB_SAVE_DC));
        FixedRolls.install(1, false);
        assertFalse(cow.saves(VultureTuning.GRAB_SAVE_DC));
    }

    @Test
    void theDcComesFromTheVulturesStrength() {
        assertEquals(13, VultureTuning.GRAB_SAVE_DC);
    }

    @Test
    void aMobIsHeldOnceAndDropsWhenTheTalonsOpen() {
        StubMob sheep = new StubMob(EntityType.SHEEP);
        MobPrey prey = new MobPrey(sheep, null);
        assertTrue(prey.seize(vulture));
        assertSame(sheep, vulture.heldEntity());
        assertSame(vulture, sheep.getVehicle());
        assertFalse(prey.seizable(), "taken");
        assertFalse(prey.seize(new DireVulture(world, new Vector3d(ABOVE))));

        vulture.openTalons();
        assertNull(vulture.heldEntity());
        assertNull(sheep.getVehicle());
        assertTrue(prey.seizable());
    }

    @Test
    void preyThatDiesInTheTalonsIsNoLongerHeld() {
        StubMob sheep = new StubMob(EntityType.SHEEP);
        new MobPrey(sheep, null).seize(vulture);
        sheep.setAlive(false);
        assertNull(vulture.heldEntity());
    }

    @Test
    void openingTheTalonsFreesThePlayer() {
        holdThePlayer();
        vulture.openTalons();
        assertEquals(-1, vulture.heldPlayer());
        assertNull(players.captor);
    }

    @Test
    void aVultureTakenOutOfTheWorldLeavesNobodyHanging() {
        holdThePlayer();
        vulture.onRemovedFromWorld();
        assertNull(players.captor);
    }

    @Test
    void whatItHoldsHangsBelowItAndCountsAsItsBody() {
        assertEquals(0f, vulture.load());
        StubMob sheep = new StubMob(EntityType.SHEEP);
        new MobPrey(sheep, null).seize(vulture);
        assertEquals(sheep.getHeight() + sheep.getLegHeight() - VultureTuning.GRIP_Y, vulture.load(), 1e-4f);
        vulture.openTalons();
        assertEquals(0f, vulture.load());
    }

    @Test
    void aStrikeAndAPeckHurt() {
        StubMob cow = new StubMob(EntityType.COW);
        float whole = cow.getHealth();
        new MobPrey(cow, null).strike(3f, ABOVE);
        assertEquals(whole - 3f, cow.getHealth(), 1e-4f);

        StubMob other = new StubMob(EntityType.COW);
        new MobPrey(other, null).peck(2f, ABOVE);
        assertEquals(whole - 2f, other.getHealth(), 1e-4f);
        assertEquals(0f, other.getVelocity().length(), 1e-4f, "a peck does not shove it out of the nest");
    }

    @Test
    void aMobTheChicksKillIsEatenWithoutDyingItsDroppingDeath() {
        boolean[] died = new boolean[1];
        StubMob chicken = new StubMob(EntityType.CHICKEN) {
            @Override
            protected void onDeath() {
                died[0] = true;
            }
        };
        new MobPrey(chicken, null).peck(100f, ABOVE);
        assertFalse(chicken.isAlive());
        assertFalse(died[0], "drops come from onDeath");
    }

    @Test
    void aChickStaysWhereItSits() {
        VultureChick chick = new VultureChick(null, new Vector3d(4.5, 64, 4.5));
        assertTrue(chick.den().contains(new Vector3d(5.5, 64, 4.5)));
        chick.applyKnockback(new org.joml.Vector3f(1, 0, 0), 20f, 10f);
        assertEquals(0f, chick.getVelocity().length());
    }
}
