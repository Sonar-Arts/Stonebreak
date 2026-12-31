package com.stonebreak.rendering.models.entities;

import com.openmason.engine.rig.JointPalette;
import com.stonebreak.mobs.sbe.GameSbeAssets;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonebreak.mobs.sbe.AnimState;
import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityPart;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** Authored reaction assets exercised through Stonebreak's real pose sampler. */
class ArchonReactionAnimationTest {
    private static final EntityAsset ASSET = GameSbeAssets.load("/sbe/Mobs/SB_Ice_Archon.sbe");

    private static JsonNode contract() throws IOException {
        try (var in = ArchonReactionAnimationTest.class.getResourceAsStream("/sbe/Mobs/ice-archon-combat/clips.json")) {
            assertNotNull(in);
            return new ObjectMapper().readTree(in);
        }
    }

    private static Map<String, Matrix4f> pose(String state, float time) {
        JointPalette palette = palette(state, time);
        Map<String, Matrix4f> result = new HashMap<>();
        var parts = ASSET.geometryFor("Default").parts();
        for (int i = 0; i < parts.size(); i++) result.put(parts.get(i).name(), palette.skinMatrix(i, new Matrix4f()));
        return result;
    }

    private static JointPalette palette(String state, float time) {
        return SbePoseSolver.pose(ASSET.geometryFor("Default"), ASSET, AnimState.single(state, time), new Matrix4f(), 0f, 0f, null,
                new JointPalette());
    }

    @Test
    void everyReactionBindsAndMatchesItsTimingContract() throws IOException {
        assertEquals("stonebreak:ice_archon", ASSET.objectId());
        var ids = ASSET.geometryFor("Default").parts().stream().map(EntityPart::id).collect(Collectors.toSet());
        for (var spec : contract().get("clips")) {
            String name = spec.get("state").asText();
            var clip = ASSET.clipFor(name);
            assertNotNull(clip, name);
            assertEquals(spec.get("durationSeconds").floatValue(), clip.duration(), 1e-6f);
            assertEquals(spec.get("loop").asBoolean(), clip.loop());
            assertEquals("BASE", clip.layer().type().name());
            var tracks = clip.document().tracks();
            assertEquals(16, tracks.size());
            for (var track : tracks) {
                assertTrue(ids.contains(track.partId()), track.partName());
                assertEquals(0f, track.keys().getFirst().time(), 1e-6f);
                assertEquals(clip.duration(), track.keys().getLast().time(), 1e-6f);
                for (var key : track.keys()) {
                    assertTrue(key.position().isFinite() && key.rotationDeg().isFinite() && key.scale().isFinite());
                    assertEquals(new Vector3f(1), key.scale());
                }
            }
        }
        assertEquals(1.65f, ASSET.clipFor("attack_slash").duration(), 1e-6f);
        assertEquals(2.05f, ASSET.clipFor("attack_overhead").duration(), 1e-6f);
        assertEquals(2.4f, ASSET.clipFor("attack_frost_cast").duration(), 1e-6f);
    }

    @Test
    void reactionsJoinTheirHoldPosesAndLegacyAttackStance() throws IOException {
        for (var spec : contract().get("clips")) {
            String name = spec.get("state").asText();
            for (boolean start : new boolean[]{true, false}) {
                var actual = pose(name, start ? 0f : spec.get("durationSeconds").floatValue());
                var expected = pose(spec.get(start ? "startPose" : "endPose").asText(), 0f);
                for (String part : actual.keySet()) {
                    assertTrue(actual.get(part).equals(expected.get(part), 2e-4f), name + ": " + part);
                }
            }
        }
        var ready = pose("combat_idle", 0f);
        for (String attack : new String[]{"attack_slash", "attack_overhead", "attack_frost_cast"}) {
            var end = pose(attack, ASSET.clipFor(attack).duration());
            for (String part : ready.keySet()) assertTrue(ready.get(part).equals(end.get(part), 2e-4f), attack + ": " + part);
        }
    }

    @Test
    void collapseStaysAboveFloorAndSwordStaysInHand() {
        for (int frame = 0; frame <= 40; frame++) {
            float time = ASSET.clipFor("death").duration() * frame / 40f;
            var matrices = pose("death", time);
            assertTrue(matrices.get("frostblade").equals(matrices.get("hand_right"), 1e-5f), "sword slipped");
            float lowest = ASSET.geometryFor("Default").posedBox(palette("death", time))[1];
            assertTrue(lowest >= -0.001f, "collapse penetrated the floor: " + lowest);
        }
    }
}
