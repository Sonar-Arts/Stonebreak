package com.stonebreak.gameplay;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@code gameProperties.facing}: off unless the SBO says so. */
class SboGameplayFacingTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void absentMeansOff() throws Exception {
        JsonNode root = JSON.readTree("{\"gameProperties\":{\"numericId\":1}}");
        assertFalse(SboGameplayCodec.readGameProperties(root).facing());
        assertTrue(SboGameplayCodec.readGameProperties(JSON.readTree("{\"gameProperties\":{\"facing\":true}}")).facing());
        assertFalse(new SboGameplay.GameProperties(1, 1f, true, true, 0, 0, false, false, 64,
                "BLOCKS", true, null, 0).facing(), "the pre-facing constructor leaves it off");
    }
}
