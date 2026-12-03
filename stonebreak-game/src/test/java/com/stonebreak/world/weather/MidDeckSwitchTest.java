package com.stonebreak.world.weather;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@code -Dstonebreak.clouds.midDeck}: the deck is drawn unless it is explicitly switched off. */
class MidDeckSwitchTest {

    @Test
    void onlyFalseOrOffSwitchesTheDeckOff() {
        assertTrue(MidDeck.enabled(null));
        assertTrue(MidDeck.enabled(""));
        assertTrue(MidDeck.enabled("true"));
        assertFalse(MidDeck.enabled("false"));
        assertFalse(MidDeck.enabled(" OFF "));
    }
}
