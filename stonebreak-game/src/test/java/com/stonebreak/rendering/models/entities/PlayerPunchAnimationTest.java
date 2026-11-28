package com.stonebreak.rendering.models.entities;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.rig.JointPalette;
import com.openmason.engine.rig.Rig;
import com.openmason.engine.rig.SocketSet;
import com.stonebreak.mobs.sbe.AnimState;
import com.stonebreak.mobs.sbe.GameSbeAssets;
import com.stonebreak.mobs.sbe.HostSockets;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The rebuilt player's third-person punch (#462; user 2026-11-28: "alter the third person punching animation to match
 * the first person one"): the {@code attacking} clip is the first-person alternating loop - a right jab landing at
 * 0.16 s, a left punch swinging in to land at 0.66 s, 29/30 s, looped - played by the graph's upper-body layer while the
 * attack is held. Upper body only; it ends where it starts; its upper body IS {@code fp_swing}'s.
 */
class PlayerPunchAnimationTest {
    private static final EntityAsset ASSET = GameSbeAssets.load("/sbe/Mobs/SB_Player.sbe");
    private static final Rig RIG = ASSET.geometryFor(EntityAsset.DEFAULT_VARIANT).rig().rig();
    /** The clip's {@code punch_impact} notifies: the right jab, then the left punch. */
    private static final float IMPACT_R = 0.16f;
    private static final float IMPACT_L = 0.66f;

    private static JointPalette pose(AnimState state) {
        return SbePoseSolver.pose(ASSET.geometryFor(EntityAsset.DEFAULT_VARIANT), ASSET, state, new Matrix4f(), 0f, 0f,
                null, new JointPalette());
    }

    private static Vector3f socket(JointPalette palette, String name) {
        SocketSet sockets = HostSockets.of(ASSET, EntityAsset.DEFAULT_VARIANT);
        Matrix4f m = sockets.frame(sockets.find(name), palette, null, null, new Matrix4f());
        assertNotNull(m, name);
        return m.getTranslation(new Vector3f());
    }

    private static Matrix4f world(JointPalette palette, String joint) {
        return palette.worldMatrix(RIG.find(joint), new Matrix4f());
    }

    @Test
    void theRightJabLandsFirstThenTheLeftPunch() {
        // punch_left sits on the +X hand (anatomical right; the old label), punch_right on the -X hand. Models face -Z.
        JointPalette ready = pose(AnimState.single("attacking", 0f));
        JointPalette jab = pose(AnimState.single("attacking", IMPACT_R));
        JointPalette hook = pose(AnimState.single("attacking", IMPACT_L));
        Vector3f r0 = socket(ready, "punch_left"), l0 = socket(ready, "punch_right");
        Vector3f rJab = socket(jab, "punch_left"), lJab = socket(jab, "punch_right");
        Vector3f rHook = socket(hook, "punch_left"), lHook = socket(hook, "punch_right");
        assertTrue(rJab.z < r0.z - 0.15f, "the right fist extends forward for the jab: " + r0 + " -> " + rJab);
        assertTrue(rJab.z < lJab.z - 0.15f, "the left waits while the right strikes: " + lJab + ", " + rJab);
        assertTrue(lHook.z < l0.z - 0.15f, "the left fist extends forward for its punch: " + l0 + " -> " + lHook);
        assertTrue(lHook.z < rHook.z - 0.15f, "the right is back while the left strikes: " + rHook + ", " + lHook);
        for (Vector3f fist : List.of(rJab, lHook)) {
            assertTrue(fist.y > 1.2f && fist.y < 1.75f, "the punches land at chest / shoulder height: " + fist);
        }
    }

    @Test
    void punchingPreservesWalkingAndSprintingLegMotion() {
        for (String gait : List.of("walking", "sprinting")) {
            for (float t : new float[]{IMPACT_R, IMPACT_L}) {
                JointPalette base = pose(AnimState.single(gait, 0.19f));
                JointPalette punch = pose(new AnimState(gait, 0.19f, List.of(new AnimState.Overlay("attacking", t, 1f))));
                for (String joint : List.of("hips", "upper_leg_l", "upper_leg_r", "lower_leg_l", "lower_leg_r",
                        "foot_l", "foot_r", "toes_l", "toes_r")) {
                    assertTrue(world(base, joint).equals(world(punch, joint), 1e-6f),
                            gait + " @" + t + ": punch changed " + joint);
                }
            }
        }
    }

    @Test
    void thePunchLoopsAndEndsWhereItStarts() {
        var clip = ASSET.clipFor("attacking");
        assertTrue(clip.loop());
        assertEquals(29f / 30f, clip.duration(), 1e-4f);
        JointPalette start = pose(AnimState.single("attacking", 0f));
        JointPalette end = pose(AnimState.single("attacking", clip.duration()));
        for (int j = 0; j < RIG.jointCount(); j++) {
            assertTrue(start.worldMatrix(j, new Matrix4f()).equals(end.worldMatrix(j, new Matrix4f()), 1e-4f),
                    RIG.joints().get(j).name() + " does not return to its start");
        }
    }

    @Test
    void theThirdPersonPunchIsTheFirstPersonOne() {
        // Same frame function in the generator (fpgen.alternating_frame): every joint the punch keys - spine up, arms,
        // hands, fingers - poses alike in attacking and fp_swing, at every time.
        var clip = ASSET.clipFor("attacking");
        assertEquals(clip.duration(), ASSET.clipFor("fp_swing").duration(), 1e-6f);
        int hips = RIG.find("hips");
        for (float t = 0f; t < clip.duration(); t += 0.05f) {
            JointPalette third = pose(AnimState.single("attacking", t));
            JointPalette first = pose(AnimState.single("fp_swing", t));
            Matrix4f hipsInv = third.worldMatrix(hips, new Matrix4f()).invert();
            Matrix4f hipsInvFp = first.worldMatrix(hips, new Matrix4f()).invert();
            for (String joint : List.of("chest", "upper_arm_r", "lower_arm_r", "hand_r", "upper_arm_l", "lower_arm_l",
                    "hand_l", "thumb_distal_r", "index_distal_l")) {
                Matrix4f a = new Matrix4f(hipsInv).mul(world(third, joint));
                Matrix4f b = new Matrix4f(hipsInvFp).mul(world(first, joint));
                assertTrue(a.equals(b, 1e-4f), joint + " @" + t + ": third person differs from first person");
            }
        }
    }
}
