package com.stonebreak.player.animation;

import com.openmason.engine.cenda.CendaKernels;
import com.openmason.engine.model.Facing;
import com.openmason.engine.model.ModelFacing;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The sleeping pose through the shipped player graph and asset: the {@code sleeping} input lies the body on the bed
 * the clip was authored for ({@code SB_Bed.sbo}, origin = the centre of the bed's foot cell, on its floor, the model
 * front toward the bed's foot), leaves the head on the pillow whatever the look, and clearing it stands the body up.
 */
class PlayerSleepPoseTest {

    private static final float DT = 1f / 60f;
    /** The bed, blocks above its cell floor / along the model's +Z: mattress top, pillow span, mattress end. */
    private static final float MATTRESS = 0.5625f, PILLOW_FROM = 0.97f, PILLOW_TO = 1.31f, MATTRESS_END = 1.375f;

    @BeforeAll
    static void needsCenda() {
        assumeTrue(CendaKernels.isAvailable(), "Cenda native kernels unavailable");
    }

    private final PlayerAnimationSet set = PlayerAnimationSet.player();

    private static void run(PlayerBodyAnimator body, PlayerPoseInputs in, float seconds) {
        int frames = Math.round(seconds / DT);
        for (int i = 0; i < frames; i++) body.update(DT, in, PlayerBodyAnimator.Events.NONE);
    }

    private Vector3f head(PlayerBodyAnimator body) {
        return body.palette().worldMatrix(set.headJoint, new Matrix4f()).getTranslation(new Vector3f());
    }

    @Test
    void theGraphHasASleepingInputAndTheAssetItsClip() {
        assertTrue(set.sleeping >= 0, "the graph declares the sleeping parameter");
        assertNotNull(set.asset().clipFor("sleeping"), "the player asset ships the sleeping clip");
    }

    @Test
    void sleepingLiesTheBodyOnTheBedWithItsHeadOnThePillow() {
        try (PlayerBodyAnimator body = new PlayerBodyAnimator(set)) {
            // A look far off to the side and down, a tool in hand: none of it may move a sleeper.
            PlayerPoseInputs in = new PlayerPoseInputs().set((short) 0, 0f, false, 60f, -40f).held(2, 0f);
            in.sleeping = true;
            run(body, in, 2f);

            Vector3f head = head(body);
            assertEquals(0f, head.x, 0.05f, "on the bed's centre line");
            assertTrue(head.y > MATTRESS + 0.05f && head.y < MATTRESS + 0.35f, "head just over the mattress: " + head.y);
            assertTrue(head.z > PILLOW_FROM && head.z < PILLOW_TO, "head over the pillow: " + head.z);

            Vector3f face = body.palette().worldMatrix(set.headJoint, new Matrix4f())
                    .transformDirection(new Vector3f(0, 0, -1)).normalize();
            assertTrue(face.y > 0.9f, "the face points up, not along the look: " + face);

            // Nothing sinks through the mattress or hangs past the head of the bed.
            Matrix4f m = new Matrix4f();
            Vector3f p = new Vector3f();
            for (int j = 0; j < set.rig().jointCount(); j++) {
                body.palette().worldMatrix(j, m).getTranslation(p);
                if (p.lengthSquared() == 0f) continue; // the root stays at the origin: it carries no body
                assertTrue(p.y > MATTRESS, "joint " + j + " under the mattress top: " + p);
                assertTrue(p.z < MATTRESS_END, "joint " + j + " past the head of the bed: " + p);
            }
        }
    }

    @Test
    void wakingStandsTheBodyBackUp() {
        try (PlayerBodyAnimator body = new PlayerBodyAnimator(set)) {
            PlayerPoseInputs in = new PlayerPoseInputs().standing();
            in.sleeping = true;
            run(body, in, 1.5f);
            assertTrue(head(body).y < 1f);
            in.sleeping = false;
            run(body, in, 1.5f);
            assertTrue(head(body).y > 1.4f, "standing again: " + head(body));
        }
    }

    /**
     * The server sends a sleeper's yaw as the bed facing's model yaw: a body at that yaw has its front (the feet end of
     * the lying pose) where the bed's front is, so the head lands on the pillow for all four facings.
     */
    @Test
    void theBedFacingYawTurnsTheBodyFrontToTheBedFront() {
        for (Facing f : Facing.values()) {
            Vector3f front = ModelFacing.forward(f.yawDegrees(), new Vector3f());
            assertEquals(f.dx(), front.x, 1e-5f, f + " x");
            assertEquals(f.dz(), front.z, 1e-5f, f + " z");
        }
    }
}
