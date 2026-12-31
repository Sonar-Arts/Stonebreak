package com.stonebreak.gameplay;

import com.stonebreak.assets.SboInCode;
import com.stonebreak.items.ToolMiningRules;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The mining data of an SBO: an item's {@code tool} section and a block's {@code material} and {@code requiredTier}. */
@Tag("regression")
class SboGameplayToolTest {

    private static SboGameplay.ToolData stonePickaxe() {
        return new SboGameplay.ToolData("pickaxe", 1, 0.2f, List.of("stone", "ore"), 131, 2.0f);
    }

    private static SboGameplay.GameProperties stoneBlock(String material, int requiredTier) {
        return new SboGameplay.GameProperties(1, 4.0f, true, true, 0, 0, false,
                false, 64, "BLOCKS", true, material, requiredTier);
    }

    @Test
    void theToolOfAnItem() {
        SboGameplay pick = SboGameplay.of(SboInCode.read("""
                "tool": {"toolClass": "pickaxe", "tier": 1, "speedMultiplier": 0.2, "materials": ["stone", "ore"], "durability": 131, "attackDamage": 2}"""));
        assertEquals(stonePickaxe(), pick.tool());
        SboGameplay.ToolData bare = SboGameplay.of(SboInCode.read("""
                "tool": {"toolClass": "shovel", "speedMultiplier": 0.5, "materials": ["dirt"]}""")).tool();
        assertNull(bare.durability());
        assertNull(bare.attackDamage());
        assertFalse(SboGameplay.of(SboInCode.read("")).hasTool());
    }

    @Test
    void whatMiningABlockAsks() {
        SboGameplay.GameProperties ore = SboGameplay.of(SboInCode.read("""
                "gameProperties": {"numericId": 1, "material": "Ore", "requiredTier": 1}""")).gameProperties();
        assertEquals("ore", ore.material(), "material is lowercased");
        assertEquals(1, ore.requiredTier());
        SboGameplay.GameProperties plain = SboGameplay.of(SboInCode.read("\"gameProperties\": {\"numericId\": 2}")).gameProperties();
        assertNull(plain.material());
        assertEquals(0, plain.requiredTier());
    }

    @Test
    void parserAcceptsTierNamesAndDropsInvalidSections() throws IOException {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        SboGameplay.ToolData named = SboGameplayCodec.readTool(mapper.readTree("""
                {"tool": {"toolClass": "Axe", "tier": "stone", "speedMultiplier": 0.2,
                          "materials": ["Wood", "wood", " "]}}"""));
        assertNotNull(named);
        assertEquals("axe", named.toolClass());
        assertEquals(1, named.tier());
        assertEquals(List.of("wood"), named.materials(), "materials lowercased, de-duplicated, blanks dropped");

        assertNull(SboGameplayCodec.readTool(mapper.readTree("{}")), "absent section ⇒ null");
        assertNull(SboGameplayCodec.readTool(mapper.readTree("{\"tool\": null}")));
        assertNull(SboGameplayCodec.readTool(mapper.readTree("{\"tool\": {\"toolClass\": \"\"}}")),
                "blank tool class ⇒ section ignored");
        assertNull(SboGameplayCodec.readTool(mapper.readTree(
                "{\"tool\": {\"toolClass\": \"axe\", \"speedMultiplier\": 0}}")));
    }

    @Test
    void resolutionRuleMatchesMaterialAndTier() {
        SboGameplay.ToolData pick = stonePickaxe();
        assertEquals(0.2f, ToolMiningRules.hardnessMultiplier(pick, "stone", 0));
        assertEquals(0.2f, ToolMiningRules.hardnessMultiplier(pick, "ORE", 1), "material match is case-insensitive");
        assertEquals(1.0f, ToolMiningRules.hardnessMultiplier(pick, "ore", 2), "tier below requiredTier ⇒ no bonus");
        assertEquals(1.0f, ToolMiningRules.hardnessMultiplier(pick, "wood", 0));
        assertEquals(1.0f, ToolMiningRules.hardnessMultiplier(pick, null, 0));

        assertEquals(0.8f, ToolMiningRules.effectiveHardness(pick, "stone", 0, 4.0f), 1e-6f);
        assertEquals(4.0f, ToolMiningRules.effectiveHardness(null, "stone", 0, 4.0f));
        assertEquals(ToolMiningRules.MIN_EFFECTIVE_HARDNESS,
                ToolMiningRules.effectiveHardness(pick, "stone", 0, 0.2f), "floor applies");
        // A multiplier >= 1 never slows a block down nor bypasses the floor logic.
        SboGameplay.ToolData blunt = new SboGameplay.ToolData("club", 0, 2f, List.of("stone"), null, null);
        assertEquals(4.0f, ToolMiningRules.effectiveHardness(blunt, "stone", 0, 4.0f));
    }

    @Test
    void recordValidation() {
        assertThrows(IllegalArgumentException.class, () -> new SboGameplay.ToolData(" ", 0, 1f, List.of(), null, null));
        assertThrows(IllegalArgumentException.class, () -> new SboGameplay.ToolData("a", -1, 1f, List.of(), null, null));
        assertThrows(IllegalArgumentException.class, () -> new SboGameplay.ToolData("a", 0, 0f, List.of(), null, null));
        assertThrows(IllegalArgumentException.class, () -> new SboGameplay.ToolData("a", 0, Float.NaN, List.of(), null, null));
        assertThrows(IllegalArgumentException.class, () -> new SboGameplay.ToolData("a", 0, 1f, List.of(), 0, null));
        assertThrows(IllegalArgumentException.class, () -> new SboGameplay.ToolData("a", 0, 1f, List.of(), null, -1f));
        assertEquals(0, stoneBlock(" ", -3).requiredTier(), "negative tier clamps to 0");
        assertNull(stoneBlock(" ", 0).material(), "blank material ⇒ null");
        assertEquals("stone", ToolMiningRules.tierName(1));
        assertEquals("7", ToolMiningRules.tierName(7));
        assertEquals(0, ToolMiningRules.parseTier("Wooden"));
        assertEquals(5, ToolMiningRules.parseTier("5"));
        assertEquals(-1, ToolMiningRules.parseTier("mythril"));
    }
}
