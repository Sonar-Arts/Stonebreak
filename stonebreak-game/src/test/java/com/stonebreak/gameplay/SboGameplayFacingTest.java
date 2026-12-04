package com.stonebreak.gameplay;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@code gameProperties.facing}: off unless the SBO says so, written only when on, read back as written. */
class SboGameplayFacingTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static SboGameplay.GameProperties block(boolean facing) {
        return new SboGameplay.GameProperties(66, 2.5f, true, true, -1, -1, false, true, 64,
                "BLOCKS", true, "wood", 0, facing);
    }

    @Test
    void absentMeansOff() throws Exception {
        JsonNode root = JSON.readTree("{\"gameProperties\":{\"numericId\":1}}");
        assertFalse(SboGameplayCodec.readGameProperties(root).facing());
        assertFalse(new SboGameplay.GameProperties(1, 1f, true, true, 0, 0, false, false, 64,
                "BLOCKS", true, null, 0).facing(), "the pre-facing constructor leaves it off");
    }

    @Test
    void onRoundTripsAndOffIsNotWritten() {
        ObjectNode on = SboGameplayCodec.encode(block(true));
        assertTrue(on.get("facing").asBoolean());
        ObjectNode root = JSON.createObjectNode();
        root.set("gameProperties", on);
        assertTrue(SboGameplayCodec.readGameProperties(root).facing());

        assertFalse(SboGameplayCodec.encode(block(false)).has("facing"), "off is the default: absent");
    }

    @Test
    void copiesKeepTheFlag() {
        assertTrue(block(true).withMining("stone", 1).facing());
        assertTrue(block(false).withFacing(true).facing());
    }
}
