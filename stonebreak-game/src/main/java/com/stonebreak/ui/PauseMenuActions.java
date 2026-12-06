package com.stonebreak.ui;

import com.stonebreak.core.Game;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.ui.chat.ChatSystem;

/**
 * What each pause-menu button does, in one place: the UI host's {@code stonebreak:screen.pause.*}
 * and {@code stonebreak:network.resync} actions (#289) call these, as do the documents' navigation
 * targets ({@code StateNavigation}).
 */
public final class PauseMenuActions {

    private PauseMenuActions() {
    }

    public static void resume(Game game) {
        game.togglePauseMenu();
    }

    public static void openStatistics(Game game) {
        game.openStatisticsScreen();
    }

    public static void openGlossary(Game game) {
        game.openGlossaryScreen();
    }

    /** Settings: a sheet over the pause menu, which stays underneath (the game stays PAUSED) and takes no clicks. */
    public static void openSettings(Game game) {
        com.stonebreak.ui.settingsMenu.SettingsOverlay settings = game.getSettingsOverlay();
        if (settings != null && game.getPauseMenu() != null && game.getPauseMenu().isVisible()) {
            settings.open();
        }
    }

    /**
     * Asks the server to re-stream the world, reports it in chat, and resumes so the re-stream is
     * visible.
     *
     * @return cubes audited, or -1 when not connected to a server
     */
    public static int resync(Game game) {
        int audited = MultiplayerSession.requestFullResync();
        ChatSystem chat = game.getChatSystem();
        if (chat != null) {
            chat.addMessage(audited >= 0
                ? "Resyncing with server (" + audited + " cubes audited)..."
                : "Resync failed: not connected to a server.");
        }
        game.togglePauseMenu();
        return audited;
    }

    /** The Looks tab of the character screen, to change the player's look in the world (#459). */
    public static void openAppearance(Game game) {
        com.stonebreak.ui.characterCreation.CharacterCreationScreen screen = game.getCharacterCreationScreen();
        if (screen == null) return;
        game.getPauseMenu().setVisible(false);
        screen.openAppearance();
    }

    /** Cleans up world state and returns to the main menu. */
    public static void quitToMenu(Game game) {
        game.leaveWorldToMenu();
    }
}
