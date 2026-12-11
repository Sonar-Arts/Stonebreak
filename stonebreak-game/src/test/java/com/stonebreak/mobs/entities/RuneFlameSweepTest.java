package com.stonebreak.mobs.entities;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.stonebreak.player.PlayerConstants;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

/** The Ember flame's reach: a short cone off the palm, generous by a creature's own size, nothing behind. */
class RuneFlameSweepTest {

    private static final Vector3d PALM = new Vector3d(0, 1.5, 0);
    private static final Vector3f AIM = new Vector3f(0, 0, -1);
    private static final double TAN = Math.tan(Math.toRadians(PlayerConstants.RUNE_EMBER_FLAME_HALF_ANGLE));

    private static boolean hit(double x, double y, double z) {
        return RuneFlameSweep.inFlame(PALM, AIM, TAN, new Vector3d(x, y, z), 0.6f, 0.9f);
    }

    @Test
    void burnsAlongTheAimOutToItsReach() {
        assertTrue(hit(0, 1.5, -1));
        assertTrue(hit(0, 1.5, -PlayerConstants.RUNE_EMBER_FLAME_RANGE));
        assertFalse(hit(0, 1.5, -PlayerConstants.RUNE_EMBER_FLAME_RANGE - 1.5), "past its reach");
        assertFalse(hit(0, 1.5, 2), "never behind the hand");
    }

    @Test
    void widensWithDistanceButNotToTheSides() {
        assertTrue(hit(1.5, 1.5, -5), "near the edge far out (cone + the creature's half-size)");
        assertFalse(hit(1.5, 1.5, -0.5), "beside the hand is out of it");
        assertFalse(hit(4, 1.5, -4), "well off the aim");
    }
}
