package com.stonebreak.rendering.models.entities;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.rig.JointPalette;
import com.openmason.engine.rig.Rig;
import com.openmason.engine.rig.SocketSet;
import com.stonebreak.mobs.sbe.AnimState;
import com.stonebreak.mobs.sbe.GameSbeAssets;
import com.stonebreak.mobs.sbe.HostSockets;
import com.stonebreak.player.PlayerConstants;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The rebuilt player's third-person punch (#462, a right cross, 0.55 s): impact early inside the 0.30 s swing, the
 * left hand up in guard, upper body only (the graph plays it in its upper-body layer), and it ends where it starts.
 */
class PlayerPunchAnimationTest {
    private static final EntityAsset ASSET = GameSbeAssets.load("/sbe/Mobs/SB_Player.sbe");
    private static final Rig RIG = ASSET.geometryFor(EntityAsset.DEFAULT_VARIANT).rig().rig();
    /** The clip's {@code punch_impact} notify. */
    private static final float IMPACT = 0.13f;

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
    void theRightFistStrikesEarlyInTheSwingWhileTheLeftGuards() {
        assertTrue(IMPACT < PlayerConstants.ATTACK_ANIMATION_DURATION, "the fist lands inside the swing");
        JointPalette hit = pose(new AnimState(null, 0f, List.of(new AnimState.Overlay("attacking", IMPACT, 1f))));
        // punch_left sits on the +X hand (anatomical right; the old label), punch_right on the -X hand.
        Vector3f right = socket(hit, "punch_left");
        Vector3f left = socket(hit, "punch_right");
        assertTrue(right.z < -0.5f, "right fist must extend in front: " + right);
        assertTrue(right.z < left.z - 0.25f, "left stays in guard while right strikes: " + left + ", " + right);
        assertTrue(right.y > 1.25f && right.y < 1.65f, "punch stays at chest/shoulder height: " + right);
    }

    @Test
    void punchingPreservesWalkingAndSprintingLegMotion() {
        for (String gait : List.of("walking", "sprinting")) {
            JointPalette base = pose(AnimState.single(gait, 0.19f));
            JointPalette punch = pose(new AnimState(gait, 0.19f, List.of(new AnimState.Overlay("attacking", IMPACT, 1f))));
            for (String joint : List.of("hips", "upper_leg_l", "upper_leg_r", "lower_leg_l", "lower_leg_r",
                    "foot_l", "foot_r", "toes_l", "toes_r")) {
                assertTrue(world(base, joint).equals(world(punch, joint), 1e-6f), gait + ": punch changed " + joint);
            }
        }
    }

    @Test
    void punchIsOneShotAndEndsWhereItStarts() {
        var clip = ASSET.clipFor("attacking");
        assertFalse(clip.loop());
        assertEquals(0.55f, clip.duration(), 1e-6f);
        JointPalette start = pose(AnimState.single("attacking", 0f));
        JointPalette end = pose(AnimState.single("attacking", clip.duration()));
        for (int j = 0; j < RIG.jointCount(); j++) {
            assertTrue(start.worldMatrix(j, new Matrix4f()).equals(end.worldMatrix(j, new Matrix4f()), 1e-5f),
                    RIG.joints().get(j).name() + " does not return to its start");
        }
    }
}
