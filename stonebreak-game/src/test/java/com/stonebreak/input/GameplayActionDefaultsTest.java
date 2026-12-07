package com.stonebreak.input;

import com.openmason.engine.input.ActionMap;
import com.openmason.engine.input.KeyChord;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** No default key does two things, and the spell-slot keys are labelled as the player presses them. */
class GameplayActionDefaultsTest {

    @Test
    void everyDefaultKeyBelongsToOneAction() {
        ActionMap<GameplayAction> defaults = GameplayAction.defaults();
        Map<Integer, GameplayAction> owner = new HashMap<>();
        for (GameplayAction a : GameplayAction.values()) {
            assertFalse(defaults.keys(a).isEmpty(), a + " has a default key");
            for (KeyChord c : defaults.keys(a)) {
                GameplayAction before = owner.put(c.key(), a);
                assertTrue(before == null || before == a, "key " + c.key() + " is bound to " + before + " and " + a);
            }
        }
    }

    @Test
    void spellKeysAreZXVCAndTheCantripG() {
        assertEquals("Z", GameplayAction.spellSlot(0).defaultKeyName());
        assertEquals("X", GameplayAction.spellSlot(1).defaultKeyName());
        assertEquals("V", GameplayAction.spellSlot(2).defaultKeyName());
        assertEquals("C", GameplayAction.spellSlot(3).defaultKeyName());
        assertNull(GameplayAction.spellSlot(4));
        assertEquals("G", GameplayAction.CAST_CANTRIP.defaultKeyName());
        assertEquals("H", GameplayAction.RUNE_POUCH.defaultKeyName());
        assertEquals("B", GameplayAction.CHARACTER.defaultKeyName());
    }
}
