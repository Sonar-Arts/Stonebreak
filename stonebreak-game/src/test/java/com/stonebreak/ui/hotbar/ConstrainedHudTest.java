package com.stonebreak.ui.hotbar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.openmason.engine.ui.paint.MasonPaint;
import com.openmason.engine.ui.runtime.UiElement;
import com.openmason.engine.ui.runtime.UiRect;
import com.stonebreak.player.combat.ConstrainedGuard;
import com.stonebreak.ui.fidelity.Elements;
import com.stonebreak.ui.runtime.GameUiDocuments;
import com.stonebreak.vehicles.PlayerRiding;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The HUD document of a player held in a Dire Vulture's talons, from the guard to the elements. */
@Tag("regression")
class ConstrainedHudTest {

    private static final int W = 1920;
    private static final int H = 1080;

    private final HudFixtures.Hud fixture = HudFixtures.hud("hurt"); // slot 4 selected
    private final PlayerRiding riding = mock(PlayerRiding.class);
    private final ConstrainedGuard guard = mock(ConstrainedGuard.class);

    @BeforeEach
    void theLuaHostIsThere() {
        assumeTrue(MasonPaint.isAvailable(), "the native UI library is not built");
        when(fixture.player().getRiding()).thenReturn(riding);
        when(fixture.player().getConstrained()).thenReturn(guard);
    }

    private DocumentHudCapture.Stage stage() throws Exception {
        return new DocumentHudCapture.Stage(GameUiDocuments.readScreen(DocumentHudCapture.ID), W, H, 1f, fixture);
    }

    @Test
    void aFreePlayerSeesNoneOfIt() throws Exception {
        try (DocumentHudCapture.Stage hud = stage()) {
            for (String part : new String[]{"#talons-left", "#talons-right", "#pinned", ".slot-dim"}) {
                assertFalse(shows(hud, part), part);
            }
        }
    }

    @Test
    void heldTheSlotsDimTheSelectedOneIsClawedAndTheTalonsLeaveTheMiddleClear() throws Exception {
        when(riding.isCaptive()).thenReturn(true);
        try (DocumentHudCapture.Stage hud = stage()) {
            assertTrue(shows(hud, "#pinned-status"));
            assertEquals(0, opacity(hud), "nothing refused yet");
            var dims = hud.view.instance().qAll(".slot-dim");
            var slots = hud.view.instance().qAll(".hud-slot");
            var claws = hud.view.instance().qAll(".slot-claw");
            assertEquals(9, dims.size());
            for (int i = 0; i < 9; i++) {
                assertEquals(slots.get(i).rect(), dims.get(i).rect(), "slot " + i + " is covered");
                assertEquals(i == 4, !Elements.collapsed(claws.get(i)), "claw on slot " + i);
            }
            UiRect left = hud.q("#talons-left").rect();
            UiRect right = hud.q("#talons-right").rect();
            assertTrue(left.x() < 0 && left.y() < 0 && right.x() + right.width() > W && right.y() < 0,
                "their cut ends are off screen");
            assertTrue(left.x() + left.width() < W / 2f - 100 && right.x() > W / 2f + 100, "the middle is clear");
        }
    }

    @Test
    void theTalonsAreNotDrawnInThirdPerson() throws Exception {
        when(riding.isCaptive()).thenReturn(true);
        when(fixture.player().isThirdPerson()).thenReturn(true);
        try (DocumentHudCapture.Stage hud = stage()) {
            assertFalse(shows(hud, "#talons-left") || shows(hud, "#talons-right"));
            assertTrue(shows(hud, "#pinned-status"));
        }
    }

    @Test
    void aRefusalShakesTheHotbarAndSpeaksThenSettles() throws Exception {
        when(riding.isCaptive()).thenReturn(true);
        try (DocumentHudCapture.Stage hud = stage()) {
            float still = hud.q("#hotbar").rect().x();
            when(guard.refusals()).thenReturn(1);
            hud.settle();
            assertNotEquals(still, hud.q("#hotbar").rect().x(), "the frame shakes");
            assertEquals(hud.q("#hotbar").rect().x() - still,
                hud.view.instance().qAll(".hud-slot").getFirst().rect().x() - (still + 8), 0.01f, "its slots with it");
            assertEquals(1, opacity(hud), "the message shows");

            hud.seconds = 2;
            hud.settle();
            assertEquals(still, hud.q("#hotbar").rect().x());
            assertEquals(0, opacity(hud));

            when(riding.isCaptive()).thenReturn(false);
            hud.settle();
            assertFalse(shows(hud, "#pinned"));
        }
    }

    private static boolean shows(DocumentHudCapture.Stage hud, String selector) {
        UiElement el = hud.q(selector);
        return el != null && !Elements.collapsed(el);
    }

    private static double opacity(DocumentHudCapture.Stage hud) {
        return Elements.number(hud.q("#pinned-message"), "opacity", 1);
    }
}
