package com.stonebreak.ui.settingsMenu;

import com.stonebreak.ui.runtime.screens.PresentationSlot;
import com.stonebreak.ui.runtime.screens.ScreenPresentation;

import java.util.function.LongSupplier;

/**
 * The settings sheet as an overlay: it opens over the menu that asked for it (the main menu, or the
 * pause menu in a world) and the game state does not change. The menu underneath stays on screen and
 * makes room (its documents read {@code settingsMenu.open}); closing gives it back.
 *
 * <p>Lifecycle only: {@link SettingsMenu} keeps every value and rule, the shipped document
 * {@value #DOCUMENT_ID} shows it. Closing is animated, so the document stays up for
 * {@link #CLOSE_SECONDS} after {@link #close()} while it slides away; {@link #isOpen()} is false
 * from the moment it was asked to close. Main thread only.
 */
public final class SettingsOverlay {

    /** The shipped document's screen id ({@code screens/settings.omui}). */
    public static final String DOCUMENT_ID = "settings";
    /** How long the sheet stays painted after closing (its slide-out). */
    public static final float CLOSE_SECONDS = 0.20f;

    private final SettingsMenu menu;
    private final PresentationSlot presentation = new PresentationSlot();
    private LongSupplier nanoClock = System::nanoTime;
    private Runnable onOpened = () -> { };
    private boolean open;
    private long hideAtNanos;

    public SettingsOverlay(SettingsMenu menu) {
        this.menu = menu;
        menu.setCloser(this::close);
    }

    /** The controller of the sheet's widgets and values. */
    public SettingsMenu menu() {
        return menu;
    }

    /** Installs (or, with null, removes) how the sheet is shown. */
    public void setPresentation(ScreenPresentation p) {
        presentation.install(p);
    }

    /** Run each time the sheet opens (the game hides the F3 overlay, which never covers it). */
    public void setOnOpened(Runnable r) {
        this.onOpened = r == null ? () -> { } : r;
    }

    /** The slide-out's clock (tests pin it). */
    public void setClock(LongSupplier nanoClock) {
        this.nanoClock = nanoClock == null ? System::nanoTime : nanoClock;
    }

    /** Opens the sheet over the current menu; a sheet still sliding away comes straight back. */
    public void open() {
        if (open) {
            return;
        }
        open = true;
        menu.opened();
        presentation.setVisible(true);
        onOpened.run();
    }

    /** Closes the sheet; it slides away over {@link #CLOSE_SECONDS}. */
    public void close() {
        if (!open) {
            return;
        }
        open = false;
        hideAtNanos = nanoClock.getAsLong() + (long) (CLOSE_SECONDS * 1_000_000_000L);
    }

    /** Closes without the slide-out: the menu underneath is going away too. */
    public void closeNow() {
        open = false;
        presentation.setVisible(false);
    }

    /** True while the sheet is open (false as soon as it was asked to close). */
    public boolean isOpen() {
        return open;
    }

    /** True while the sheet is on screen, its slide-out included. */
    public boolean isShowing() {
        return presentation.isVisible();
    }

    /** Once per frame: drops the document when the slide-out is over. */
    public void tick() {
        if (!open && presentation.isVisible() && nanoClock.getAsLong() - hideAtNanos >= 0) {
            presentation.setVisible(false);
        }
    }

    /** Paints the sheet where the frame renderer asks for it (above the menu underneath). */
    public void render(int windowWidth, int windowHeight) {
        tick();
        presentation.paint(windowWidth, windowHeight);
    }
}
