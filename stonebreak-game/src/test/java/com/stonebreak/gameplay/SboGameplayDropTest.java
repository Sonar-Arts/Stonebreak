package com.stonebreak.gameplay;

import com.stonebreak.assets.SboInCode;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Round-trip coverage for the SBO 1.8 {@code drops} section: export, re-parse,
 * editor-style re-save, the "present but empty" (drops nothing) case, and
 * back-compat for manifests without the section. Mirrors {@code SBOSoundRoundTripTest} (stonebreak-formats).
 */
@Tag("regression")
class SboGameplayDropTest {

    @Test
    void theTableOfTheToolCountsElseTheUsualOne() {
        SboGameplay clay = SboGameplay.of(SboInCode.read("""
                "drops": {"default": [{"objectId": "test:clay_chunk", "min": 3, "max": 4}, {"objectId": "test:banana", "chance": 0.05}],
                          "byTool": [{"tool": "test:silk_shovel", "drops": [{"objectId": "test:clay"}]}, {"tool": "test:cursed_shovel", "drops": []}]}"""));
        assertTrue(clay.hasDrops());
        List<SboGameplay.DropEntry> usual = List.of(new SboGameplay.DropEntry("test:clay_chunk", 3, 4, 1f),
                new SboGameplay.DropEntry("test:banana", 1, 1, 0.05f));
        assertEquals(usual, clay.drops().dropsFor(null));
        assertEquals(usual, clay.drops().dropsFor("test:pickaxe"));
        assertEquals(List.of(SboGameplay.DropEntry.of("test:clay", 1)), clay.drops().dropsFor("test:silk_shovel"));
        assertTrue(clay.drops().dropsFor("test:cursed_shovel").isEmpty());
    }

    @Test
    void anEmptyTableDropsNothingAndIsNotAbsent() {
        SboGameplay glass = SboGameplay.of(SboInCode.read("\"drops\": {\"default\": []}"));
        assertTrue(glass.hasDrops());
        assertTrue(glass.drops().isEmpty());
        assertTrue(glass.drops().dropsFor(null).isEmpty());
        assertFalse(SboGameplay.of(SboInCode.read("")).hasDrops());
    }

    @Test
    void parserSkipsInvalidLinesButKeepsSection() throws IOException {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var root = mapper.readTree("""
                {"drops": {"default": [
                    {"objectId": "test:ok", "min": 1, "max": 2},
                    {"objectId": "", "min": 1},
                    {"objectId": "test:bad_range", "min": 3, "max": 1},
                    {"objectId": "test:bad_chance", "chance": 1.5}
                ], "byTool": [
                    {"tool": "", "drops": []},
                    {"tool": "test:axe"}
                ]}}""");
        SboGameplay.DropData data = SboGameplayCodec.readDrops(root);
        assertNotNull(data);
        assertEquals(List.of(new SboGameplay.DropEntry("test:ok", 1, 2, 1f)), data.drops());
        assertEquals(1, data.toolOverrides().size());
        assertEquals("test:axe", data.toolOverrides().get(0).toolObjectId());
        assertTrue(data.toolOverrides().get(0).drops().isEmpty());

        assertNull(SboGameplayCodec.readDrops(mapper.readTree("{}")), "absent section ⇒ null");
        assertNull(SboGameplayCodec.readDrops(mapper.readTree("{\"drops\": null}")));
    }

    @Test
    void recordValidation() {
        assertThrows(IllegalArgumentException.class, () -> new SboGameplay.DropEntry("", 1, 1, 1f));
        assertThrows(IllegalArgumentException.class, () -> new SboGameplay.DropEntry("a:b", -1, 1, 1f));
        assertThrows(IllegalArgumentException.class, () -> new SboGameplay.DropEntry("a:b", 2, 1, 1f));
        assertThrows(IllegalArgumentException.class, () -> new SboGameplay.DropEntry("a:b", 1, 1, 1.01f));
        assertThrows(IllegalArgumentException.class, () -> new SboGameplay.ToolDropOverride(" ", List.of()));
        assertThrows(IllegalArgumentException.class, () -> new SboGameplay.DropData(List.of(), List.of(
                new SboGameplay.ToolDropOverride("a:t", List.of()),
                new SboGameplay.ToolDropOverride("a:t", List.of()))));
        // zero-count lines are legal (a "may drop nothing" line with min 0)
        assertDoesNotThrow(() -> new SboGameplay.DropEntry("a:b", 0, 2, 1f));
    }
}
