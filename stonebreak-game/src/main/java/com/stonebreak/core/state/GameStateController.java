package com.stonebreak.core.state;

import com.stonebreak.core.Game;
import com.stonebreak.core.GameState;
import com.stonebreak.input.MouseCaptureManager;
import com.stonebreak.player.CharacterStats;
import com.stonebreak.rpg.CharacterPanelTab;
import com.stonebreak.ui.MainMenu;
import com.stonebreak.ui.PauseMenu;
import com.stonebreak.ui.statisticsScreen.StatisticsScreen;
import com.stonebreak.ui.characterScreen.CharacterScreen;
import com.stonebreak.ui.inventoryScreen.InventoryScreen;
import com.stonebreak.ui.recipeScreen.RecipeScreen;
import com.stonebreak.ui.workbench.WorkbenchScreen;
import com.stonebreak.ui.furnace.FurnaceScreen;

/**
 * Owns game state transitions, the pause flag, and UI toggles. Extracted
 * from the {@code setState/togglePauseMenu/toggleInventoryScreen/...}
 * methods on {@link Game} so state machine concerns live in one place.
 */
public final class GameStateController {

    private final Game game;

    private GameState currentState = GameState.STARTUP_INTRO;
    private GameState previousGameState = GameState.STARTUP_INTRO;
    private boolean paused = false;

    /**
     * Baseline of the spendable RPG state captured when the inventory/character
     * panel opens. Non-null only while that panel session is active; the exit
     * "Save changes?" prompt compares against it and restores it on "No".
     */
    private CharacterStats.RpgSnapshot rpgSessionBaseline;

    /** The close action deferred while the "Save changes?" prompt is showing. */
    private Runnable pendingExitAction;

    public GameStateController(Game game) {
        this.game = game;
    }

    public GameState getState() {
        return currentState;
    }

    public GameState getPreviousGameState() {
        return previousGameState;
    }

    public boolean isPaused() {
        return paused;
    }

    /**
     * Sets the current game state, records the previous state, updates the
     * pause flag, refreshes main-menu splash text when returning to
     * {@link GameState#MAIN_MENU}, and nudges mouse capture.
     */
    public void setState(GameState state) {
        // While a Focus battle is live, "back to gameplay" means back to the battle. Every resume path
        // (pause menu, settings, statistics, glossary) ends in setState(PLAYING), so redirecting here
        // keeps the parked player and its cinematic camera from ever being simulated as free roam.
        // FocusBattle clears its active flag before it asks for PLAYING, so its own exits pass through.
        if (state == GameState.PLAYING && com.stonebreak.battle.stage.FocusBattle.isActive()) {
            state = GameState.FOCUS_BATTLE;
        }
        // Quitting to the main menu has already torn the arena session down (WorldLifecycle.resetWorld);
        // release the battle's camera/FOV/screen bindings with it.
        if (state == GameState.MAIN_MENU) {
            com.stonebreak.battle.stage.FocusBattle.shutdown();
        }

        boolean stateChanged = this.currentState != state && state != null;
        if (stateChanged) {
            this.previousGameState = this.currentState;
        }
        this.currentState = state;

        // Bound the RPG "unsaved changes" session to the inventory/character panel:
        // snapshot when entering it from outside, drop it when leaving it. Switching
        // between the two panels (or layering the recipe book on top) keeps the same
        // session, so the baseline survives the whole stay in the panel.
        if (stateChanged) {
            boolean wasUi = isPanelSessionState(previousGameState);
            boolean isUi = isPanelSessionState(state);
            if (isUi && !wasUi) {
                beginRpgSession();
            } else if (!isUi && wasUi) {
                endRpgSession();
            }
        }

        // Leaving the join screen abandons a connect still in flight: it finishing later must not
        // drop the player into a world from whatever screen they went to instead.
        if (stateChanged && previousGameState == GameState.JOIN_WORLD_SCREEN
                && com.stonebreak.network.MultiplayerSession.getMode()
                        == com.stonebreak.network.MultiplayerSession.Mode.MENU) {
            com.stonebreak.network.MultiplayerSession.cancelPendingJoin();
        }

        // Leaving LOADING by any route other than LoadingScreen.hide() (a failed build, a disconnect):
        // the loading screen stops showing, so its document never lingers in the input stack (#299).
        if (stateChanged && previousGameState == GameState.LOADING && game.getLoadingScreen() != null) {
            game.getLoadingScreen().dismiss();
        }

        // Leaving gameplay for any screen (inventory, character sheet, workbench, furnace, chest, recipe
        // book, pause...): cancel the block break in progress and drop the held buttons, so a break can
        // neither finish behind the menu nor resume from a button the menu's document swallowed (#454).
        // BlockBreaker also cancels on its own once the world actions stop asking for it.
        if (stateChanged && previousGameState == GameState.PLAYING) {
            com.stonebreak.player.Player player = Game.getPlayer();
            if (player != null) {
                player.stopBreakingBlock();
            }
            if (game.getInputHandler() != null) {
                game.getInputHandler().clearMouseButtonStates();
            }
        }

        // Entering gameplay from any menu/UI state: drop residual mouse button
        // state so the click that closed the menu (or a release swallowed by a
        // menu-routed callback) can't trigger attacks/block breaking on its own.
        if (stateChanged && state == GameState.PLAYING
                && game.getInputHandler() != null) {
            game.getInputHandler().clearMouseButtonStates();
        }

        MainMenu mainMenu = game.getMainMenu();
        if (state == GameState.MAIN_MENU && mainMenu != null) {
            mainMenu.refreshSplashText();
        }

        if (state == GameState.WORLD_SELECT && game.getWorldSelectScreen() != null) {
            game.getWorldSelectScreen().refreshWorlds();
        }

        if (state == GameState.HOST_WORLD_SELECT && game.getHostWorldScreen() != null) {
            game.getHostWorldScreen().onShow();
        }
        if (state == GameState.JOIN_WORLD_SCREEN && game.getJoinWorldScreen() != null) {
            game.getJoinWorldScreen().onShow();
        }
        // The documents of screens that are a state follow it (after the screens' onShow refreshes, #299).
        com.stonebreak.ui.runtime.screens.StateScreens.get().stateChanged(state);
        // Container screens that stay open under another state (the recipe book over a crafting
        // table) show their document only in their own state (#300).
        if (game.getWorkbenchScreen() != null) {
            game.getWorkbenchScreen().syncPresentation(state);
        }
        if (game.getInventoryScreen() != null) {
            game.getInventoryScreen().syncPresentation(state);
        }
        if (game.getCharacterScreen() != null) {
            game.getCharacterScreen().syncPresentation(state); // #301
        }

        // Tear down any active session when returning to the main menu. In the two-world model
        // singleplayer also runs an integrated server + local client, so tear those down too.
        if (state == GameState.MAIN_MENU
                && com.stonebreak.network.MultiplayerSession.isInWorld()) {
            com.stonebreak.network.MultiplayerSession.shutdown();
        }

        // Flush per-session world state when returning to the main menu so chat
        // history and cheat flags do not leak into the next world load.
        if (state == GameState.MAIN_MENU) {
            com.stonebreak.ui.chat.ChatSystem chatSystem = game.getChatSystem();
            if (chatSystem != null) {
                chatSystem.clear();
            }
            game.setCheatsEnabled(false);
            // The live backdrop: a quiet showcase world behind the menu (no-op if one runs already).
            com.stonebreak.ui.mainMenu.showcase.MenuShowcase.get().onMenuEntered();
        }

        // The settings sheet belongs to the menu it opened over: when that menu's state goes, so does it.
        if (stateChanged) {
            com.stonebreak.ui.settingsMenu.SettingsOverlay settings = game.getSettingsOverlay();
            if (settings != null) {
                settings.closeNow();
            }
        }

        updatePauseState(state);

        MouseCaptureManager mouseCaptureManager = game.getMouseCaptureManager();
        if (mouseCaptureManager != null) {
            mouseCaptureManager.updateCaptureState();
        }
    }

    private void updatePauseState(GameState state) {
        switch (state) {
            case STARTUP_INTRO, MODEL_SETUP, MAIN_MENU, LOADING, PAUSED, WORKBENCH_UI,
                 MULTIPLAYER_MENU, HOST_WORLD_SELECT, JOIN_WORLD_SCREEN,
                 WORLD_SELECT, CHARACTER_CREATION, TERRAIN_MAPPER, STATISTICS, GLOSSARY -> paused = true;
            // FOCUS_BATTLE keeps its own clock (GameLoop ticks FocusBattle instead of the world), so it
            // is never "paused"; opening the pause menu over it switches to PAUSED like any other state.
            case PLAYING, INVENTORY_UI, RECIPE_BOOK_UI, CHARACTER_SHEET_UI, FURNACE_UI, CHEST_UI, RUNES_UI,
                 FOCUS_BATTLE -> paused = false;
        }
    }

    public void togglePauseMenu() {
        PauseMenu pauseMenu = game.getPauseMenu();
        if (pauseMenu == null) return;

        boolean newPauseState = !pauseMenu.isVisible();
        pauseMenu.setVisible(newPauseState);

        if (newPauseState) {
            setState(GameState.PAUSED);
        } else {
            setState(GameState.PLAYING); // resumes into FOCUS_BATTLE while a battle is live, see setState
        }
    }

    public void toggleInventoryScreen() {
        InventoryScreen inventoryScreen = game.getInventoryScreen();
        if (inventoryScreen == null) return;

        if (inventoryScreen.isVisible()) {
            closeInventoryScreen();
        } else {
            openInventoryScreen();
        }
    }

    /** Opens the inventory from gameplay, starting a fresh RPG session. */
    public void openInventoryScreen() {
        InventoryScreen inventoryScreen = game.getInventoryScreen();
        if (inventoryScreen == null) return;
        inventoryScreen.setVisible(true);
        setState(GameState.INVENTORY_UI);
    }

    /**
     * Closes the inventory back to gameplay. If the player made point allocations
     * since it opened, a "Save changes?" prompt intercepts the exit first.
     */
    public void closeInventoryScreen() {
        InventoryScreen inventoryScreen = game.getInventoryScreen();
        if (inventoryScreen == null || !inventoryScreen.isVisible()) return;
        if (interceptExit(this::doCloseInventoryScreen)) {
            return;
        }
        doCloseInventoryScreen();
    }

    private void doCloseInventoryScreen() {
        InventoryScreen inventoryScreen = game.getInventoryScreen();
        if (inventoryScreen == null) return;
        inventoryScreen.setVisible(false);
        PauseMenu pauseMenu = game.getPauseMenu();
        if (pauseMenu == null || !pauseMenu.isVisible()) {
            setState(GameState.PLAYING);
        }
    }

    /** Moves from the character sheet to the inventory without a save prompt. */
    public void switchToInventory() {
        CharacterScreen characterScreen = game.getCharacterScreen();
        if (characterScreen != null) {
            characterScreen.setVisible(false);
        }
        InventoryScreen inventoryScreen = game.getInventoryScreen();
        if (inventoryScreen != null) {
            inventoryScreen.setVisible(true);
        }
        setState(GameState.INVENTORY_UI);
    }

    public void toggleCharacterScreen() {
        CharacterScreen characterScreen = game.getCharacterScreen();
        if (characterScreen == null) return;

        if (characterScreen.isVisible()) {
            closeCharacterScreen();
        } else {
            // the Character tab is the inventory screen (paper doll, vitals, points, backpack)
            toggleInventoryScreen();
        }
    }

    /** Opens the character sheet from gameplay, starting a fresh RPG session. */
    public void openCharacterScreen() {
        CharacterScreen characterScreen = game.getCharacterScreen();
        if (characterScreen == null) return;
        characterScreen.setVisible(true);
        setState(GameState.CHARACTER_SHEET_UI);
    }

    /**
     * Closes the character sheet back to gameplay. Point allocations made since it
     * opened trigger the "Save changes?" prompt first.
     */
    public void closeCharacterScreen() {
        CharacterScreen characterScreen = game.getCharacterScreen();
        if (characterScreen == null || !characterScreen.isVisible()) return;
        if (interceptExit(this::doCloseCharacterScreen)) {
            return;
        }
        doCloseCharacterScreen();
    }

    private void doCloseCharacterScreen() {
        CharacterScreen characterScreen = game.getCharacterScreen();
        if (characterScreen == null) return;
        characterScreen.setVisible(false);
        PauseMenu pauseMenu = game.getPauseMenu();
        if (pauseMenu == null || !pauseMenu.isVisible()) {
            setState(GameState.PLAYING);
        }
    }

    /** Moves from the inventory to the character sheet without a save prompt. */
    public void switchToCharacter() {
        switchToCharacter(null);
    }

    /** Moves from the inventory to the character sheet at the given tab. */
    public void switchToCharacter(CharacterPanelTab tab) {
        CharacterScreen characterScreen = game.getCharacterScreen();
        if (characterScreen == null) return;
        if (tab != null) {
            characterScreen.getController().setActiveTab(tab);
        }
        characterScreen.setVisible(true);
        InventoryScreen inventoryScreen = game.getInventoryScreen();
        if (inventoryScreen != null) {
            inventoryScreen.setVisible(false);
        }
        setState(GameState.CHARACTER_SHEET_UI);
    }

    public void openWorkbenchScreen(com.openmason.engine.util.BlockPos pos) {
        WorkbenchScreen workbenchScreen = game.getWorkbenchScreen();
        if (workbenchScreen != null && currentState == GameState.PLAYING && !paused) {
            setState(GameState.WORKBENCH_UI);
            workbenchScreen.open(pos);
        }
    }

    public void closeWorkbenchScreen() {
        WorkbenchScreen workbenchScreen = game.getWorkbenchScreen();
        if (workbenchScreen != null && workbenchScreen.isVisible()) {
            workbenchScreen.close();
            if (currentState == GameState.WORKBENCH_UI) {
                setState(GameState.PLAYING);
            }
        }
    }

    public void openFurnaceScreen(com.openmason.engine.util.BlockPos pos) {
        FurnaceScreen furnaceScreen = game.getFurnaceScreen();
        if (furnaceScreen != null && currentState == GameState.PLAYING && !paused) {
            setState(GameState.FURNACE_UI);
            furnaceScreen.open(pos);
        }
    }

    public void closeFurnaceScreen() {
        FurnaceScreen furnaceScreen = game.getFurnaceScreen();
        if (furnaceScreen != null && furnaceScreen.isVisible()) {
            furnaceScreen.close();
            if (currentState == GameState.FURNACE_UI) {
                setState(GameState.PLAYING);
            }
        }
    }

    public void openChestScreen(com.openmason.engine.util.BlockPos pos) {
        com.stonebreak.ui.chest.ChestScreen chestScreen = game.getChestScreen();
        if (chestScreen != null && currentState == GameState.PLAYING && !paused) {
            setState(GameState.CHEST_UI);
            chestScreen.open(pos);
        }
    }

    public void closeChestScreen() {
        com.stonebreak.ui.chest.ChestScreen chestScreen = game.getChestScreen();
        if (chestScreen != null && chestScreen.isVisible()) {
            chestScreen.close();
            if (currentState == GameState.CHEST_UI) {
                setState(GameState.PLAYING);
            }
        }
    }

    /**
     * Opens the Arcanist's Runes screen from live gameplay; nothing for anyone else. {@code source}
     * says whether this may be a rest (a campfire, a slept-through night) or only the pouch.
     */
    public void openRuneScreen(com.stonebreak.ui.runes.RuneScreenController.Source source) {
        com.stonebreak.ui.runes.RuneScreen runeScreen = game.getRuneScreen();
        com.stonebreak.player.Player player = Game.getPlayer();
        if (runeScreen != null && player != null && currentState == GameState.PLAYING && !paused
                && com.stonebreak.player.combat.arcanist.ArcanistAbilityController.isArcanist(player.getCharacterStats())) {
            setState(GameState.RUNES_UI);
            runeScreen.open(source);
        }
    }

    public void closeRuneScreen() {
        com.stonebreak.ui.runes.RuneScreen runeScreen = game.getRuneScreen();
        if (runeScreen != null && runeScreen.isVisible()) {
            runeScreen.close();
            if (currentState == GameState.RUNES_UI) {
                setState(GameState.PLAYING);
            }
        }
    }

    /** Enters the Focus battle state. Only from live gameplay; the coordinator owns everything else. */
    public void openFocusBattle() {
        if (currentState == GameState.PLAYING && !paused) {
            setState(GameState.FOCUS_BATTLE);
        }
    }

    /** Leaves the Focus battle state back to gameplay. No-op in any other state. */
    public void closeFocusBattle() {
        if (currentState == GameState.FOCUS_BATTLE) {
            setState(GameState.PLAYING);
        }
    }

    public void openRecipeBookScreen() {
        RecipeScreen recipeScreen = game.getRecipeBookScreen();
        if (recipeScreen == null) return;

        PauseMenu pauseMenu = game.getPauseMenu();
        boolean allowOpen =
            currentState == GameState.WORKBENCH_UI
            || currentState == GameState.INVENTORY_UI
            || (currentState == GameState.PLAYING && (pauseMenu == null || !pauseMenu.isVisible()));

        if (allowOpen) {
            setState(GameState.RECIPE_BOOK_UI);
            recipeScreen.onOpen();
        }
    }

    /**
     * Opens the character screen at the given tab, switching from any current state.
     * If the character screen is already visible, just switches the active tab.
     */
    public void openCharacterTab(CharacterPanelTab tab) {
        CharacterScreen characterScreen = game.getCharacterScreen();
        if (characterScreen == null) return;

        characterScreen.getController().setActiveTab(tab);

        if (!characterScreen.isVisible()) {
            switchToCharacter(tab);
        }
    }

    public void openStatisticsScreen() {
        StatisticsScreen statsScreen = game.getStatisticsScreen();
        if (statsScreen == null) return;
        PauseMenu pauseMenu = game.getPauseMenu();
        if (pauseMenu != null) pauseMenu.setVisible(false);
        statsScreen.setVisible(true);
        setState(GameState.STATISTICS);
    }

    public void closeStatisticsScreen() {
        StatisticsScreen statsScreen = game.getStatisticsScreen();
        if (statsScreen != null) statsScreen.setVisible(false);
        PauseMenu pauseMenu = game.getPauseMenu();
        if (pauseMenu != null) pauseMenu.setVisible(true);
        setState(GameState.PAUSED);
    }

    public void openGlossaryScreen() {
        com.stonebreak.ui.glossaryScreen.GlossaryScreen glossaryScreen = game.getGlossaryScreen();
        if (glossaryScreen == null) return;
        PauseMenu pauseMenu = game.getPauseMenu();
        if (pauseMenu != null) pauseMenu.setVisible(false);
        glossaryScreen.setVisible(true);
        setState(GameState.GLOSSARY);
    }

    public void closeGlossaryScreen() {
        com.stonebreak.ui.glossaryScreen.GlossaryScreen glossaryScreen = game.getGlossaryScreen();
        if (glossaryScreen != null) glossaryScreen.setVisible(false);
        PauseMenu pauseMenu = game.getPauseMenu();
        if (pauseMenu != null) pauseMenu.setVisible(true);
        setState(GameState.PAUSED);
    }

    public void closeRecipeBookScreen() {
        RecipeScreen recipeScreen = game.getRecipeBookScreen();
        if (recipeScreen != null && currentState == GameState.RECIPE_BOOK_UI) {
            recipeScreen.onClose();
            setState(returnStateFromRecipeBook());
        }
    }

    /**
     * Death hook (issue #351): returns every panel-held stack (the inventory's cursor stack and
     * 2x2 crafting grid, the workbench's and furnace's carried stacks) to the player's inventory
     * and force-closes the item-holding panels, so {@code DeathHandler.dropAllItems()} sweeps
     * them up with the rest of the inventory. Must run before that drop. The character sheet
     * holds no items but is hidden too: the state ends in PLAYING, and a sheet still flagged
     * visible there is undrawn yet swallows world clicks, scroll and Escape. A pending
     * "Save changes?" prompt is dismissed rather than run: death is not a panel exit the player
     * chose, so nothing is saved or reverted.
     */
    public void onPlayerDied() {
        closeRecipeBookScreen(); // state-guarded; returns to the container still open underneath
        InventoryScreen inventoryScreen = game.getInventoryScreen();
        if (inventoryScreen != null) {
            inventoryScreen.returnHeldItemsToPlayer(); // safe when nothing is held
            inventoryScreen.setVisible(false);
        }
        CharacterScreen characterScreen = game.getCharacterScreen();
        if (characterScreen != null) {
            characterScreen.setVisible(false);
        }
        closeWorkbenchScreen();
        closeFurnaceScreen();
        closeChestScreen();
        closeRuneScreen();
        endRpgSession();
        com.stonebreak.ui.saveChanges.SaveChangesDialog saveChangesDialog = game.getSaveChangesDialog();
        if (saveChangesDialog != null) {
            saveChangesDialog.setVisible(false);
        }
        setState(GameState.PLAYING); // unpauses and refreshes mouse capture; idempotent
    }

    // ─────────────────────────────────────────────── RPG session / save prompt

    /** States that share the inventory/character panel's "unsaved changes" session. */
    private static boolean isPanelSessionState(GameState s) {
        return s == GameState.INVENTORY_UI
                || s == GameState.CHARACTER_SHEET_UI
                || s == GameState.RECIPE_BOOK_UI;
    }

    /** Captures the baseline the "Save changes?" prompt restores against. */
    private void beginRpgSession() {
        com.stonebreak.player.Player player = Game.getPlayer();
        if (player == null) return;
        rpgSessionBaseline = player.getCharacterStats().snapshotRpgState();
        pendingExitAction = null;
    }

    private void endRpgSession() {
        boolean wasOpen = rpgSessionBaseline != null;
        rpgSessionBaseline = null;
        pendingExitAction = null;
        if (wasOpen) {
            // Report the kept (or reverted) allocations now: the server commits them with this
            // closing report, before any attack could commit the session's undone spends (#421).
            com.stonebreak.network.client.ClientWorldView client =
                    com.stonebreak.network.MultiplayerSession.getClient();
            if (client != null) {
                client.flushPlayerPrefs();
            }
        }
    }

    /**
     * True while the inventory/character panel's save-or-discard session is open. Prefs
     * reports sent meanwhile are provisional: the server keeps their spends refundable until
     * the session ends (issue #421).
     */
    public boolean isRpgSessionOpen() {
        return rpgSessionBaseline != null;
    }

    /** The state the open panel session began with (what No restores and right-click refunds stop at); null when none is open. */
    public CharacterStats.RpgSnapshot rpgSessionBaseline() {
        return rpgSessionBaseline;
    }

    /** True while the open panel session holds allocations not yet confirmed (the Character tab's Confirm button). */
    public boolean hasPendingRpgChanges() {
        return hasUnsavedChanges();
    }

    /**
     * The Character tab's Confirm button (a placeholder until the level-up flow exists): keeps what was allocated
     * this panel session. The session goes on from here, so those points are no longer refunded by a right press
     * or by answering No to "Save changes?", and closing the panel right after asks nothing. The server
     * is told at once, so the save holds them from here on.
     */
    public void confirmRpgAllocations() {
        if (rpgSessionBaseline == null) return;
        com.stonebreak.player.Player player = Game.getPlayer();
        if (player == null) return;
        rpgSessionBaseline = player.getCharacterStats().snapshotRpgState();
        com.stonebreak.network.client.ClientWorldView client =
                com.stonebreak.network.MultiplayerSession.getClient();
        if (client != null) {
            client.commitPlayerPrefs();
        }
    }

    /** True when the player made RPG allocations since the panel session began. */
    private boolean hasUnsavedChanges() {
        if (rpgSessionBaseline == null) return false;
        com.stonebreak.player.Player player = Game.getPlayer();
        if (player == null) return false;
        return player.getCharacterStats().hasChangedSince(rpgSessionBaseline);
    }

    /**
     * Routes a panel-close through the "Save changes?" prompt when the player holds
     * unspent allocations. Returns true when the close was intercepted (the caller
     * must not close); false means proceed with the close.
     */
    private boolean interceptExit(Runnable closeAction) {
        if (!hasUnsavedChanges()) {
            endRpgSession();
            return false;
        }
        pendingExitAction = closeAction;
        game.getSaveChangesDialog().setVisible(true);
        return true;
    }

    /** Save changes? → Yes: keep the allocations and leave the panel. */
    public void confirmSaveChanges() {
        endRpgSession();
        finishPendingExit();
    }

    /** Save changes? → No: revert the session's allocations and leave the panel. */
    public void confirmDiscardChanges() {
        if (rpgSessionBaseline != null) {
            com.stonebreak.player.Player player = Game.getPlayer();
            if (player != null) {
                player.getCharacterStats().restoreRpgState(rpgSessionBaseline);
            }
        }
        endRpgSession();
        finishPendingExit();
    }

    /** Dismisses the prompt and stays in the panel. */
    public void cancelSaveChanges() {
        game.getSaveChangesDialog().setVisible(false);
        pendingExitAction = null;
    }

    private void finishPendingExit() {
        Runnable action = pendingExitAction;
        pendingExitAction = null;
        game.getSaveChangesDialog().setVisible(false);
        if (action != null) {
            action.run();
        }
    }

    /**
     * Where closing the recipe book goes: the screen it was opened over, unless that screen closed in
     * the meantime (a crafting table broken by another player abandons its screen while the book is up,
     * #300). Returning to WORKBENCH_UI with no table open left the world paused with nothing drawn.
     */
    private GameState returnStateFromRecipeBook() {
        if (previousGameState == GameState.WORKBENCH_UI
                && (game.getWorkbenchScreen() == null || !game.getWorkbenchScreen().isVisible())) {
            return GameState.PLAYING;
        }
        if (previousGameState == GameState.INVENTORY_UI
                && (game.getInventoryScreen() == null || !game.getInventoryScreen().isVisible())) {
            return GameState.PLAYING;
        }
        return previousGameState;
    }

}
