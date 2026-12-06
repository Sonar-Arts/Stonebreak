package com.stonebreak.ui.runes;

import com.stonebreak.core.Game;

/**
 * The Arcanist's Runes screen: the rune pouch and spell slots, and the rest. The controller keeps
 * every rule of the screen; a {@link Presentation} (the shipped document {@code screens/runes.omui},
 * {@link RuneDocument}) draws it and sends its clicks to the {@code stonebreak:runes} actions.
 */
public class RuneScreen {

    /** The way the screen shows while the lifecycle stays here. */
    public interface Presentation extends com.stonebreak.ui.runtime.screens.ScreenPresentation {
    }

    private final RuneScreenController controller;
    private Presentation presentation;

    public RuneScreen(RuneScreenController controller) {
        this.controller = controller;
    }

    public void setPresentation(Presentation presentation) {
        if (this.presentation != null && isVisible()) {
            this.presentation.hidden();
        }
        this.presentation = presentation;
        if (presentation != null && isVisible()) {
            presentation.shown();
        }
    }

    public void open(RuneScreenController.Source source) {
        controller.open(source);
        if (presentation != null) {
            presentation.shown();
        }
    }

    public void close() {
        controller.close();
        if (presentation != null) {
            presentation.hidden();
        }
    }

    public boolean isVisible() {
        return controller.isVisible();
    }

    public boolean presentationShowing() {
        return presentation != null && presentation.showing();
    }

    public void render() {
        if (presentation != null && isVisible()) {
            presentation.paint(Game.getWindowWidth(), Game.getWindowHeight());
        }
    }

    public RuneScreenController getController() {
        return controller;
    }
}
