package com.stonebreak.gameplay;

import com.stonebreak.assets.SboInCode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Round-trip coverage for the {@code held} grip (#458): export, re-parse, editor-style re-save, the legacy top-level
 * layout the shipped SBOs keep, and record validation. Mirrors {@link SboGameplayWeaponRoundTripTest}.
 */
@Tag("regression")
class SboGameplayHeldTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void theCodecReadsAndDropsInvalidSections() throws IOException {
        SboGameplay.HeldData h = SboGameplayCodec.readHeld(JSON.readTree("""
                {"held": {"socket": " grip_r ", "position": [0, 0.25, -0.25], "rotation": [-45, -90, 0], "scale": 0.7}}"""));
        assertEquals(new SboGameplay.HeldData("grip_r", new SboGameplay.Vec3(0f, 0.25f, -0.25f),
                new SboGameplay.Vec3(-45f, -90f, 0f), 0.7f), h);
        assertTrue(SboGameplay.of(SboInCode.read("\"held\": {\"socket\": \"grip_l\"}")).hasHeld(), "shipped SBOs keep it top level");
        assertFalse(SboGameplay.of(SboInCode.read("")).hasHeld());

        assertNull(SboGameplayCodec.readHeld(JSON.readTree("{}")), "absent section = the kind's default");
        assertNull(SboGameplayCodec.readHeld(JSON.readTree("{\"held\": {\"position\": [0, 0, 0]}}")),
                "no socket = section ignored");
        assertNull(SboGameplayCodec.readHeld(JSON.readTree(
                "{\"held\": {\"socket\": \"grip_r\", \"position\": [0, 0]}}")), "a short vector = section ignored");
        assertNull(SboGameplayCodec.readHeld(JSON.readTree(
                "{\"held\": {\"socket\": \"grip_r\", \"scale\": -1}}")), "a negative scale = section ignored");
    }

    @Test
    void recordValidation() {
        assertThrows(IllegalArgumentException.class, () -> new SboGameplay.HeldData(" ", null, null, 1f));
        assertThrows(NullPointerException.class, () -> new SboGameplay.HeldData(null, null, null, 1f));
        assertThrows(IllegalArgumentException.class, () -> new SboGameplay.HeldData("grip_r", null, null, 0f));
        assertThrows(IllegalArgumentException.class, () -> new SboGameplay.Vec3(Float.NaN, 0f, 0f));
        assertEquals(SboGameplay.Vec3.ZERO, new SboGameplay.HeldData("grip_r", null, null, 1f).position());
    }
}
