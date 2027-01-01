package com.stonebreak.gameplay;

import com.stonebreak.assets.SboInCode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Round-trip coverage for the {@code dictionaries} and {@code fuelTable} sections. */
class SboGameplayDictionaryTest {

    @Test
    void legacyTopLevelFieldsAreRead() {
        String root = """
                {"dictionaries": [" stonebreak:logs ", "", "#stonebreak:logs", "stonebreak:fuel"],
                 "fuelTable": {"entries": [{"ingredient": "#stonebreak:logs", "burnTicks": 300},
                                           {"ingredient": "", "burnTicks": 5},
                                           {"ingredient": "stonebreak:stick", "burnTicks": 0}]}}""";
        SboGameplay g = SboGameplayCodec.decode(root);
        // trimmed, blank dropped, a stray '#' stripped, duplicates collapsed, order kept
        assertEquals(List.of("stonebreak:logs", "stonebreak:fuel"), g.dictionaries());
        assertEquals(List.of(new SboGameplay.FuelTableEntry("#stonebreak:logs", 300)), g.fuelTable().entries());
    }

    @Test
    void anObjectWithoutThemIsInNone() {
        assertTrue(SboGameplay.of(SboInCode.read("")).dictionaries().isEmpty());
        assertFalse(SboGameplay.of(SboInCode.read("\"tool\": {\"toolClass\": \"axe\", \"speedMultiplier\": 1}")).hasDictionaries());
        assertTrue(SboGameplay.of(SboInCode.read("\"dictionaries\": [\"a:b\"]")).hasDictionaries());
    }
}
