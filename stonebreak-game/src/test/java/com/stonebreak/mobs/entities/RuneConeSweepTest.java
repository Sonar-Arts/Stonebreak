package com.stonebreak.mobs.entities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.stonebreak.player.combat.magic.runes.RuneCone;
import com.stonebreak.player.combat.magic.runes.RuneType;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

/** A channelled cantrip's reach: a short cone off the palm, generous by a creature's own size, nothing behind. */
class RuneConeSweepTest {

    private static final Vector3d PALM = new Vector3d(0, 1.5, 0);
    private static final Vector3f AIM = new Vector3f(0, 0, -1);

    private static boolean hit(RuneCone cone, double x, double y, double z) {
        return RuneConeSweep.inCone(PALM, AIM, Math.tan(Math.toRadians(cone.halfAngle())), cone.range(),
                new Vector3d(x, y, z), 0.6f, 0.9f);
    }

    @Test
    void reachesAlongTheAimOutToItsRange() {
        for (RuneCone cone : RuneCone.values()) {
            assertTrue(hit(cone, 0, 1.5, -1), cone.name());
            assertTrue(hit(cone, 0, 1.5, -cone.range()), cone.name());
            assertFalse(hit(cone, 0, 1.5, -cone.range() - 1.5), cone.name() + ": past its reach");
            assertFalse(hit(cone, 0, 1.5, 2), cone.name() + ": never behind the hand");
        }
    }

    @Test
    void widensWithDistanceButNotToTheSides() {
        assertTrue(hit(RuneCone.FLAME, 1.5, 1.5, -5), "near the edge far out (cone + the creature's half-size)");
        assertFalse(hit(RuneCone.FLAME, 1.5, 1.5, -0.5), "beside the hand is out of it");
        assertFalse(hit(RuneCone.FLAME, 4, 1.5, -4), "well off the aim");
    }

    @Test
    void theSprayIsShorterAndWiderThanTheFlame() {
        assertTrue(RuneCone.SPRAY.halfAngle() > RuneCone.FLAME.halfAngle());
        assertFalse(hit(RuneCone.FLAME, 2.4, 1.5, -3.5), "past the flame's edge");
        assertTrue(hit(RuneCone.SPRAY, 2.4, 1.5, -3.5), "inside the spray's");
        assertTrue(hit(RuneCone.FLAME, 0, 1.5, -5.5), "within the flame's reach");
        assertFalse(hit(RuneCone.SPRAY, 0, 1.5, -5.5), "past the spray's");
    }

    @Test
    void everyElementHasItsCone() {
        assertEquals(RuneCone.FLAME, RuneCone.of(RuneType.FIRE));
        assertEquals(RuneCone.SPRAY, RuneCone.of(RuneType.WATER));
        for (RuneType t : RuneType.values()) {
            if (t.isElement()) assertEquals(t, RuneCone.of(t).element(), "every element can stream");
            else assertNull(RuneCone.of(t));
        }
    }
}
