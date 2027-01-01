package com.stonebreak.rendering.models.entities;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Shipped Monk clips exercised through the runtime rig. Since #462 they are the old player's Monk clips retargeted
 * onto the rebuilt body (states {@code deprecated_*}, to be replaced): baked on their 60 fps grid, keyed on the new
 * skeleton's bones.
 */
class PlayerCombatAnimationTest {
    private static final EntityAsset ASSET = GameSbeAssets.load("/sbe/Mobs/SB_Player.sbe");
    private static final Rig RIG = ASSET.geometryFor(EntityAsset.DEFAULT_VARIANT).rig();

    /** The body joints every retargeted clip keys (fingers vary with what the old clip moved). */
    private static final java.util.Set<String> BODY = java.util.Set.of("hips", "spine", "chest", "head",
            "upper_arm_l", "lower_arm_l", "hand_l", "upper_arm_r", "lower_arm_r", "hand_r",
            "upper_leg_l", "lower_leg_l", "foot_l", "upper_leg_r", "lower_leg_r", "foot_r");

    private static JsonNode contract() throws IOException {
        try (var in = PlayerCombatAnimationTest.class.getResourceAsStream("/sbe/Mobs/player-combat/clips.json")) {
            assertNotNull(in);
            return new ObjectMapper().readTree(in);
        }
    }

    private static JointPalette palette(String state, float time) {
        return SbePoseSolver.pose(ASSET.geometryFor(EntityAsset.DEFAULT_VARIANT), ASSET,
                AnimState.single(state == null ? "(rest)" : state, time), new Matrix4f(), 0f, 0f, null,
                new JointPalette());
    }

    /** Every joint's world matrix, by joint name. */
    private static Map<String, Matrix4f> pose(String state, float time) {
        JointPalette p = palette(state, time);
        Map<String, Matrix4f> out = new HashMap<>();
        for (int j = 0; j < RIG.jointCount(); j++) out.put(RIG.joints().get(j).name(), p.worldMatrix(j, new Matrix4f()));
        return out;
    }

    @Test
    void timingContractMatchesEmbeddedClipsAndEveryTrackBinds() throws IOException {
        assertEquals("stonebreak:Player", ASSET.objectId());
        JsonNode contract = contract();
        var bones = RIG.joints().stream()
                .filter(j -> j.kind() == com.openmason.engine.rig.RigJoint.Kind.BONE)
                .map(com.openmason.engine.rig.RigJoint::id).collect(Collectors.toSet());
        for (var spec : contract.get("clips")) {
            String state = spec.get("state").asText();
            assertTrue(state.startsWith("deprecated_"), state + ": the old Monk clips are marked deprecated");
            var clip = ASSET.clipFor(state);
            assertNotNull(clip, state);
            assertEquals(spec.get("durationSeconds").floatValue(), clip.duration(), 1e-5f, state);
            assertEquals(spec.get("loop").asBoolean(), clip.loop(), state);
            assertEquals("BASE", clip.layer().type().name(), state);
            var tracks = clip.document().tracks();
            var keyed = tracks.stream().map(t -> RIG.joints().get(RIG.find(t.partId())).name())
                    .collect(Collectors.toSet());
            assertTrue(keyed.containsAll(BODY), state + " keys the whole body: " + keyed);
            for (var track : tracks) {
                assertTrue(bones.contains(track.partId()), state + ": " + track.partName());
                assertFalse(track.keys().isEmpty());
                assertEquals(0f, track.keys().getFirst().time(), 1e-6f);
                assertEquals(clip.duration(), track.keys().getLast().time(), 1e-5f);
                for (var key : track.keys()) {
                    assertTrue(key.position().isFinite() && key.rotationDeg().isFinite() && key.scale().isFinite());
                    assertEquals(new Vector3f(1), key.scale(), "combat poses must not shrink the hands");
                }
            }
            for (var cue : spec.get("cues")) {
                float time = cue.get("timeSeconds").floatValue();
                assertTrue(time >= 0f && time <= clip.duration(), state + " cue outside the clip " + time);
            }
        }
    }

    @Test
    void actionsAndTerminalLoopsJoinTheirDocumentedPoses() throws IOException {
        for (var spec : contract().get("clips")) {
            String state = spec.get("state").asText();
            for (boolean start : List.of(true, false)) {
                String target = spec.get(start ? "startPose" : "endPose").asText();
                // "rest" meant the OLD model's rest; its retarget is not the rebuilt body's bind pose. Clip-to-clip
                // joins still hold.
                if (target.equals("rest")) continue;
                var actual = pose(state, start ? 0f : spec.get("durationSeconds").floatValue());
                var expected = pose(target.equals("rest") ? null : target, 0f);
                // The body joins; the fingers retarget from the old hand's own pose and may differ at the seams.
                for (String joint : BODY) {
                    assertTrue(actual.get(joint).equals(expected.get(joint), 2e-3f),
                            state + (start ? " start " : " end ") + joint + " != " + target);
                }
            }
        }
    }

    @Test
    void supportingFeetRemainPlantedDuringAttacksAndIdle() {
        // The ball of each foot (the toes joint) and the ankle. The kick lifts the -X foot (the old clip's "right").
        for (String state : List.of("deprecated_combat_idle", "deprecated_strike", "deprecated_flurry",
                "deprecated_stunning_strike", "deprecated_guard", "deprecated_parry", "deprecated_hurt",
                "deprecated_kick")) {
            var initial = pose(state, 0f);
            for (int i = 0; i <= 36; i++) {
                var current = pose(state, ASSET.clipFor(state).duration() * i / 36f);
                for (String side : List.of("l", "r")) {
                    if (state.equals("deprecated_kick") && side.equals("l")) continue;
                    for (String joint : List.of("foot_" + side, "toes_" + side)) {
                        var before = initial.get(joint).getTranslation(new Vector3f());
                        var after = current.get(joint).getTranslation(new Vector3f());
                        assertTrue(before.distance(after) < .01f, state + " slid support " + joint + ": "
                                + before.distance(after));
                    }
                }
            }
        }
    }

    @Test
    void strikesReachForwardAndFingerSegmentsFollowTheirHand() {
        SocketSet sockets = HostSockets.of(ASSET, EntityAsset.DEFAULT_VARIANT);
        Matrix4f fist = sockets.frame(sockets.find("punch_left"), palette("deprecated_strike", .38f), null, null,
                new Matrix4f());
        assertNotNull(fist);
        Vector3f at = fist.getTranslation(new Vector3f());
        assertTrue(at.z < -.45f && at.y > 1.2f && at.y < 1.65f, "strike contact: " + at);
        // Finger segments follow their hand through the bone chain hand -> proximal -> intermediate -> distal.
        for (String side : List.of("l", "r")) {
            for (String finger : List.of("index", "middle", "ring", "little", "thumb")) {
                int proximal = RIG.find(finger + "_proximal_" + side);
                int intermediate = RIG.find(finger + "_intermediate_" + side);
                int distal = RIG.find(finger + "_distal_" + side);
                assertEquals(RIG.find("hand_" + side), RIG.joints().get(proximal).parent(), finger + side);
                assertEquals(proximal, RIG.joints().get(intermediate).parent());
                assertEquals(intermediate, RIG.joints().get(distal).parent());
            }
        }
    }
}
