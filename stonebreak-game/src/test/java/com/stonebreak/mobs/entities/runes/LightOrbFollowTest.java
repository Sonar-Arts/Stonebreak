package com.stonebreak.mobs.entities.runes;

import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Glint orb's follow: it settles up and to the right of the eye, keeps pace with a steady walk instead of falling
 * behind, eases (never jumps) after a turn of the head, comes in out of walls, and jumps to a teleported caster.
 */
class LightOrbFollowTest {

    private static final float DT = 1f / 60f;
    /** Looking straight down -Z (Camera yaw -90): right is +X, up is +Y. */
    private static final Vector3f AHEAD_NEG_Z = LightOrbFollow.look(-90, 0);

    private static void run(LightOrbFollow f, Vector3d eye, Vector3f look, float seconds) {
        for (int i = 0; i < Math.round(seconds / DT); i++) f.step(DT, eye, look, null);
    }

    @Test
    void itSettlesUpAndToTheRightOfTheEye() {
        Vector3d eye = new Vector3d(0, 65.6, 0);
        LightOrbFollow f = new LightOrbFollow(new Vector3d(-0.2, 65.4, -0.4)); // leaves the left fingertip
        run(f, eye, AHEAD_NEG_Z, 4f);
        Vector3d p = new Vector3d(f.position()).sub(eye);
        assertEquals(LightOrbFollow.RIGHT, p.x, 1e-3, "to the right");
        assertEquals(LightOrbFollow.UP, p.y, 1e-3, "above the eye");
        assertEquals(-LightOrbFollow.AHEAD, p.z, 1e-3, "ahead");
    }

    @Test
    void aSteadyWalkCarriesItAlongWithoutLag() {
        Vector3d eye = new Vector3d(0, 65.6, 0);
        LightOrbFollow f = new LightOrbFollow(new Vector3d(eye));
        run(f, eye, AHEAD_NEG_Z, 3f);
        for (int i = 0; i < 600; i++) { // 10 s at 5.6 blocks/s (a sprint), straight ahead
            eye.z -= 5.6 * DT;
            f.step(DT, eye, AHEAD_NEG_Z, null);
        }
        Vector3d spot = f.spot(eye, AHEAD_NEG_Z, null, new Vector3d());
        assertTrue(f.position().distance(spot) < 0.05, "kept pace: " + f.position().distance(spot));
    }

    @Test
    void aTurnOfTheHeadMovesItSmoothlyNotAtOnce() {
        Vector3d eye = new Vector3d(0, 65.6, 0);
        LightOrbFollow f = new LightOrbFollow(new Vector3d(eye));
        run(f, eye, AHEAD_NEG_Z, 4f);
        Vector3f turned = LightOrbFollow.look(0, 0); // a snap 90 degrees right
        Vector3d last = new Vector3d(f.position());
        double fastest = 0;
        for (int i = 0; i < 120; i++) {
            f.step(DT, eye, turned, null);
            fastest = Math.max(fastest, f.position().distance(last) / DT);
            last.set(f.position());
        }
        Vector3d spot = f.spot(eye, turned, null, new Vector3d());
        assertTrue(fastest < 4.0, "drifts over, no snap: " + fastest + " blocks/s");
        assertTrue(f.position().distance(spot) < 0.2, "arrived within two seconds");
    }

    @Test
    void aSpotInsideAWallIsPulledTowardTheEye() {
        Vector3d eye = new Vector3d(0.5, 65.6, 0.5);
        LightOrbFollow f = new LightOrbFollow(new Vector3d(eye));
        // A wall from z <= -0.3 on: the full spot (1.1 ahead) is inside it.
        Vector3d spot = f.spot(eye, AHEAD_NEG_Z, (x, y, z) -> z <= -0.3, new Vector3d());
        assertTrue(spot.z > -0.3, "out of the wall: " + spot);
        assertTrue(spot.x > eye.x && spot.y > eye.y, "still up and to the right");
    }

    @Test
    void aTeleportedCasterIsJoinedAtOnce() {
        Vector3d eye = new Vector3d(0, 65.6, 0);
        LightOrbFollow f = new LightOrbFollow(new Vector3d(eye));
        run(f, eye, AHEAD_NEG_Z, 2f);
        eye.set(500, 80, -300);
        f.step(DT, eye, AHEAD_NEG_Z, null);
        assertTrue(f.position().distance(f.spot(eye, AHEAD_NEG_Z, null, new Vector3d())) < 1e-6);
    }
}
