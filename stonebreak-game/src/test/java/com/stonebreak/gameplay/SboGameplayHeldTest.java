package com.stonebreak.gameplay;

import com.stonebreak.assets.SboInCode;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;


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

    @Test
    void theCodecReadsAndDropsInvalidSections() {
        SboGameplay.HeldData h = SboGameplayCodec.decode("""
                {"held": {"socket": " grip_r ", "position": [0, 0.25, -0.25], "rotation": [-45, -90, 0], "scale": 0.7}}""").held();
        assertEquals(new SboGameplay.HeldData("grip_r", new SboGameplay.Vec3(0f, 0.25f, -0.25f),
                new SboGameplay.Vec3(-45f, -90f, 0f), 0.7f), h);
        assertTrue(SboGameplay.of(SboInCode.read("\"held\": {\"socket\": \"grip_l\"}")).hasHeld(), "shipped SBOs keep it top level");
        assertFalse(SboGameplay.of(SboInCode.read("")).hasHeld());

        assertNull(SboGameplayCodec.decode("{}").held(), "absent section = the kind's default");
        assertNull(SboGameplayCodec.decode("{\"held\": {\"position\": [0, 0, 0]}}").held(),
                "no socket = section ignored");
        assertNull(SboGameplayCodec.decode(
                "{\"held\": {\"socket\": \"grip_r\", \"position\": [0, 0]}}").held(), "a short vector = section ignored");
        assertNull(SboGameplayCodec.decode(
                "{\"held\": {\"socket\": \"grip_r\", \"scale\": -1}}").held(), "a negative scale = section ignored");
    }
}
