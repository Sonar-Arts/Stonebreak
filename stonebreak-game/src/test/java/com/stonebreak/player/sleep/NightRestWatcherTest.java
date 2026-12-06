package com.stonebreak.player.sleep;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NightRestWatcherTest {

    @Test
    void wakingOnALaterDayIsANightSleptThrough() {
        NightRestWatcher w = new NightRestWatcher();
        assertFalse(w.update(true, 5, 0.05f));
        assertFalse(w.update(true, 5, 0.05f));
        assertTrue(w.update(false, 6, 0.05f));
        assertFalse(w.update(false, 6, 0.05f), "only once");
    }

    @Test
    void theMorningMayArriveJustAfterTheWake() {
        NightRestWatcher w = new NightRestWatcher();
        w.update(true, 5, 0.05f);
        assertFalse(w.update(false, 5, 0.05f));
        assertFalse(w.update(false, 5, 0.5f));
        assertTrue(w.update(false, 6, 0.05f));
    }

    @Test
    void gettingUpBeforeMorningGrantsNothing() {
        NightRestWatcher w = new NightRestWatcher();
        w.update(true, 5, 0.05f);
        for (int i = 0; i < 100; i++) {
            assertFalse(w.update(false, 5, 0.05f));
        }
        assertFalse(w.update(false, 6, 0.05f), "the day changed long after getting up");
    }

    @Test
    void neverSleepingGrantsNothing() {
        NightRestWatcher w = new NightRestWatcher();
        assertFalse(w.update(false, 5, 0.05f));
        assertFalse(w.update(false, 6, 0.05f));
    }
}
