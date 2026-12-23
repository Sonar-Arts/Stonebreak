package com.stonebreak.mobs.sbe;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.rig.JointPalette;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The Dire Vulture's clips run into each other: no joint jumps at a change, and the new clip is reached. */
class ClipBodyAnimatorTest {

    private static final float FRAME = 1f / 60f;
    private static final float FADE = 0.35f;
    /** No part of the bird outruns this, in model units a second; a cut moves a wing tip by over a unit at once. */
    private static final float FASTEST = 30f;

    private final EntityAsset vulture = GameSbeAssets.load("/sbe/Mobs/SB_Dire_Vulture.sbe");

    private static final String[][] CHANGES = {{"Idle", "Flap"}, {"Flap", "Glide"}, {"Glide", "Flap"},
            {"Glide", "Swoop"}, {"Swoop", "Flap"}, {"Swoop", "Carry"}, {"Carry", "Flap"}, {"Glide", "Idle"}};

    @Test
    void aChangeOfClipHasNoJump() {
        for (String[] change : CHANGES) {
            float worst = worstStep(change[0], change[1]);
            assertTrue(worst <= FASTEST * FRAME, change[0] + " to " + change[1] + " jumps " + worst);
        }
    }

    /** The farthest anything moves in one frame, over a second of each clip. */
    private float worstStep(String from, String to) {
        try (ClipBodyAnimator body = new ClipBodyAnimator(vulture, "default", FADE)) {
            float worst = 0f;
            JointPalette before = new JointPalette();
            for (int i = 0; i < 120; i++) {
                body.update(FRAME, i < 60 ? from : to, i * FRAME);
                if (i > 0) {
                    worst = Math.max(worst, farthest(before, body.palette()));
                }
                before.copyFrom(body.palette());
            }
            return worst;
        }
    }

    @Test
    void itEndsUpInTheNewClip() {
        try (ClipBodyAnimator body = new ClipBodyAnimator(vulture, "default", FADE);
             ClipBodyAnimator plain = new ClipBodyAnimator(vulture, "default", FADE)) {
            for (int i = 0; i < 60; i++) {
                body.update(FRAME, i < 20 ? "Idle" : "Glide", i * FRAME);
            }
            plain.update(FRAME, "Glide", 59 * FRAME);
            assertEquals(0f, farthest(plain.palette(), body.palette()), 1e-3f);
        }
    }

    /** The farthest any joint's end is from where the other pose has it. */
    private static float farthest(JointPalette a, JointPalette b) {
        float most = 0f;
        for (int j = 0; j < a.count(); j++) {
            for (Vector3f point : new Vector3f[] {new Vector3f(), new Vector3f(0.5f, 0f, 0f), new Vector3f(0f, 0f, 0.5f)}) {
                Vector3f there = b.worldMatrix(j, new Matrix4f()).transformPosition(point, new Vector3f());
                most = Math.max(most, a.worldMatrix(j, new Matrix4f()).transformPosition(point).distance(there));
            }
        }
        return most;
    }
}
