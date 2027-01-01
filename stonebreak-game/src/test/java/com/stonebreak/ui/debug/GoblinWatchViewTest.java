package com.stonebreak.ui.debug;

import com.stonebreak.network.packet.world.GoblinWatchS2C;
import com.stonebreak.ui.DebugOverlay;
import com.stonebreak.ui.runtime.contracts.DebugContracts;
import com.openmason.engine.ui.data.UiValue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The client side of the goblin watch: the server's cards as overlay cards, and the compact frame readout. */
class GoblinWatchViewTest {

    @AfterEach
    void off() {
        GoblinWatchView.clear();
    }

    @Test
    void theServersCardsBecomeOverlayCardsCampsLeftBandsRight() {
        GoblinWatchView.apply(new GoblinWatchS2C(true, List.of(
                new GoblinWatchS2C.Card("Camp 0 64 0", List.of(
                        new GoblinWatchS2C.Row(false, "food", "0.0 meals cooked", 3),
                        new GoblinWatchS2C.Row(true, "Pack of 2 - roam", "", 0),
                        new GoblinWatchS2C.Row(false, "LC #4", "Eat", 0))),
                new GoblinWatchS2C.Card("Band of 3 (no camp)", List.of(
                        new GoblinWatchS2C.Row(false, "camp", "looking for a site", 2))))));
        assertTrue(GoblinWatchView.active());
        List<DebugCard> cards = GoblinWatchView.cards();
        assertEquals(2, cards.size());
        assertEquals(DebugCard.Column.LEFT, cards.get(0).column());
        assertEquals(DebugCard.Column.RIGHT, cards.get(1).column());
        DebugCard.Line food = cards.get(0).lines().getFirst();
        assertEquals("food", food.label());
        assertEquals(DebugCard.Tone.BAD, food.tone());
        assertTrue(cards.getFirst().lines().get(1).section());
    }

    @Test
    void anInactiveUpdateTurnsTheViewOff() {
        GoblinWatchView.apply(new GoblinWatchS2C(true, List.of()));
        assertTrue(GoblinWatchView.active());
        GoblinWatchView.apply(GoblinWatchS2C.off());
        assertFalse(GoblinWatchView.active());
        assertTrue(GoblinWatchView.cards().isEmpty());
    }

    @Test
    void theFrameReadoutSaysWhenItIsCompact() {
        UiValue.Obj full = DebugContracts.frameValue(DebugOverlayFixtures.frame(false));
        UiValue.Obj compact = DebugContracts.frameValue(new DebugOverlay.Frame(FrameTimeHistory.Stats.EMPTY, new double[0], true));
        assertEquals(UiValue.of(false), full.fields().get("compact"));
        assertEquals(UiValue.of(true), compact.fields().get("compact"));
    }
}
