package com.stonebreak.ui.hotbar.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.stonebreak.ui.hotbar.core.ConstrainedCue.State;
import org.junit.jupiter.api.Test;

/** When the constrained cue shows, shakes and speaks. */
class ConstrainedCueTest {

    private final ConstrainedCue cue = new ConstrainedCue();

    @Test
    void aFreePlayerShowsNothing() {
        assertEquals(State.FREE, cue.at(5, false, 3, true, true));
    }

    @Test
    void beingHeldShowsWithoutShakingWhateverWasRefusedBefore() {
        State s = cue.at(5, true, 7, true, true);
        assertTrue(s.held() && s.talons());
        assertEquals(0f, s.shake());
        assertEquals(0f, s.message());
    }

    @Test
    void eachRefusalStartsTheShakeAndTheMessageOver() {
        cue.at(0, true, 0, true, true);
        State first = cue.at(1, true, 1, true, true);
        assertEquals(1f, first.shake());
        assertEquals(1f, first.message());

        assertEquals(0f, cue.at(1 + ConstrainedCue.SHAKE_SECONDS, true, 1, true, true).shake(), "the shake is over");
        assertEquals(1f, cue.at(2, true, 1, true, true).message(), "the message still shows");
        assertEquals(0f, cue.at(1 + ConstrainedCue.MESSAGE_SECONDS, true, 1, true, true).message());

        State again = cue.at(3, true, 2, true, true);
        assertEquals(1f, again.shake());
        assertEquals(1f, again.message());
    }

    @Test
    void theShakeDiesAwayAndTheMessageFades() {
        float early = 0;
        float late = 0;
        for (double t = 0; t < ConstrainedCue.SHAKE_SECONDS; t += 0.005) {
            float v = Math.abs(ConstrainedCue.shake(t));
            assertTrue(v <= 1f);
            if (t < ConstrainedCue.SHAKE_SECONDS / 2) {
                early = Math.max(early, v);
            } else {
                late = Math.max(late, v);
            }
        }
        assertTrue(late < early / 2, "it decays: " + early + " then " + late);
        assertEquals(0.5f, ConstrainedCue.message(ConstrainedCue.MESSAGE_SECONDS - ConstrainedCue.MESSAGE_FADE / 2));
    }

    @Test
    void theTalonsAreFirstPersonOnly() {
        State s = cue.at(0, true, 0, false, true);
        assertTrue(s.held());
        assertFalse(s.talons());
    }

    @Test
    void reducedMotionKeepsTheMessageButHoldsStill() {
        cue.at(0, true, 0, true, false);
        State s = cue.at(0.2, true, 1, true, false);
        assertEquals(0f, s.shake());
        assertEquals(0f, s.sway());
        assertEquals(1f, s.message());
    }

    @Test
    void beingDroppedClearsTheCueAtOnce() {
        cue.at(0, true, 0, true, true);
        cue.at(1, true, 1, true, true);
        assertEquals(State.FREE, cue.at(1.1, false, 1, true, true));
        assertEquals(0f, cue.at(1.2, true, 1, true, true).message(), "a new grab starts quiet");
    }
}
