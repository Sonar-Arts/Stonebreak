package com.stonebreak.gameplay;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@code gameProperties.facing}: off unless the SBO says so. */
class SboGameplayFacingTest {

    @Test
    void absentMeansOff() {
        assertFalse(SboGameplayCodec.decode("{\"gameProperties\":{\"numericId\":1}}").gameProperties().facing());
        assertTrue(SboGameplayCodec.decode("{\"gameProperties\":{\"facing\":true}}").gameProperties().facing());
        assertFalse(new SboGameplay.GameProperties(1, 1f, true, true, 0, 0, false, false, 64,
                "BLOCKS", true, null, 0).facing(), "the pre-facing constructor leaves it off");
    }
}
