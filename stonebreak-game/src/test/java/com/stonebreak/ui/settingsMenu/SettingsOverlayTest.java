package com.stonebreak.ui.settingsMenu;

import com.stonebreak.ui.runtime.screens.ScreenPresentation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The settings sheet's lifecycle as an overlay: it shows when opened, stops being open the moment it
 * is closed but stays on screen for its slide-out, and goes at once when the menu underneath goes.
 */
class SettingsOverlayTest {

    /** Records what the overlay tells its presentation. */
    private static final class Recorder implements ScreenPresentation {
        final List<String> calls = new ArrayList<>();

        @Override public void shown() { calls.add("shown"); }
        @Override public void hidden() { calls.add("hidden"); }
        @Override public boolean paint(int w, int h) { calls.add("paint"); return true; }
    }

    private final long[] nanos = {0};
    private final Recorder shown = new Recorder();

    private SettingsOverlay overlay() {
        SettingsOverlay o = new SettingsOverlay(new SettingsMenu());
        o.setPresentation(shown);
        o.setClock(() -> nanos[0]);
        return o;
    }

    private void advance(float seconds) {
        nanos[0] += (long) (seconds * 1_000_000_000L);
    }

    @Test
    void openingShowsTheSheetAndTellsTheGame() {
        SettingsOverlay o = overlay();
        int[] opened = {0};
        o.setOnOpened(() -> opened[0]++);
        assertFalse(o.isOpen());
        assertFalse(o.isShowing());

        o.open();
        o.open(); // already open: nothing more
        assertTrue(o.isOpen());
        assertTrue(o.isShowing());
        assertEquals(List.of("shown"), shown.calls);
        assertEquals(1, opened[0]);
    }

    @Test
    void closingKeepsTheSheetOnScreenForItsSlideOut() {
        SettingsOverlay o = overlay();
        o.open();
        o.close();
        assertFalse(o.isOpen(), "closed for input at once");
        assertTrue(o.isShowing(), "still painted while it slides away");

        advance(SettingsOverlay.CLOSE_SECONDS / 2);
        o.render(1920, 1080);
        assertTrue(o.isShowing());
        assertEquals(List.of("shown", "paint"), shown.calls);

        advance(SettingsOverlay.CLOSE_SECONDS);
        o.render(1920, 1080);
        assertFalse(o.isShowing());
        assertEquals(List.of("shown", "paint", "hidden"), shown.calls, "hidden, and not painted again");
    }

    @Test
    void reopeningDuringTheSlideOutKeepsTheSameSheet() {
        SettingsOverlay o = overlay();
        o.open();
        o.close();
        o.open();
        advance(SettingsOverlay.CLOSE_SECONDS * 2);
        o.tick();
        assertTrue(o.isOpen());
        assertTrue(o.isShowing(), "the old slide-out's deadline no longer applies");
        assertEquals(List.of("shown"), shown.calls);
    }

    @Test
    void theMenuUnderneathGoingAwayDropsTheSheetAtOnce() {
        SettingsOverlay o = overlay();
        o.open();
        o.closeNow();
        assertFalse(o.isOpen());
        assertFalse(o.isShowing());
        assertEquals(List.of("shown", "hidden"), shown.calls);
    }

    @Test
    void backClosesTheSheet() {
        SettingsOverlay o = overlay();
        o.open();
        assertTrue(o.menu().press("back", 0f));
        assertFalse(o.isOpen(), "Back is the overlay's close");
        assertTrue(o.isShowing());
    }
}
