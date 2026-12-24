package com.stonebreak.core.render;

import java.io.FileWriter;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.Arrays;

import org.lwjgl.opengl.GL;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.stonebreak.core.Game;
import com.stonebreak.core.GameState;
import com.openmason.engine.platform.window.Window;
import com.stonebreak.player.Player;
import com.stonebreak.rendering.Renderer;
import com.stonebreak.ui.worldHud.DamageNumbers;
import com.stonebreak.ui.DebugOverlay;
import com.stonebreak.ui.DeathMenu;
import com.stonebreak.ui.LoadingScreen;
import com.stonebreak.ui.PauseMenu;
import com.stonebreak.ui.characterScreen.CharacterScreen;
import com.stonebreak.ui.chat.ChatSystem;
import com.stonebreak.ui.furnace.FurnaceScreen;
import com.stonebreak.ui.glossaryScreen.GlossaryScreen;
import com.stonebreak.ui.inventoryScreen.InventoryScreen;
import com.stonebreak.ui.recipeScreen.RecipeScreen;
import com.stonebreak.ui.statisticsScreen.StatisticsScreen;
import com.stonebreak.ui.workbench.WorkbenchScreen;
import com.stonebreak.world.World;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER;
import static org.lwjgl.opengl.GL15.GL_ELEMENT_ARRAY_BUFFER;
import static org.lwjgl.opengl.GL15.glBindBuffer;
import static org.lwjgl.opengl.GL20.glUseProgram;
import static org.lwjgl.opengl.GL30.glBindVertexArray;

/**
 * Draws one frame: picks the screen for the current {@link GameState}, or the 3D world plus its HUD
 * and menu layers.
 *
 * <p>Every full-screen menu here is Skija-backed and brackets its own GL state, so this class only
 * decides <em>what</em> is drawn and in what order — it never opens a UI frame of its own.</p>
 */
public final class FrameRenderer {

    private static final Logger logger = LoggerFactory.getLogger(FrameRenderer.class);

    private static final String CRASH_LOG = "crash_log.txt";

    /** In-game states that keep the crosshair/hotbar/chat HUD on screen. */
    private static final java.util.Set<GameState> HUD_STATES = java.util.EnumSet.of(
            GameState.PLAYING, GameState.PAUSED, GameState.INVENTORY_UI, GameState.RECIPE_BOOK_UI,
            GameState.CHARACTER_SHEET_UI, GameState.FURNACE_UI, GameState.WORKBENCH_UI, GameState.CHEST_UI,
            GameState.RUNES_UI);

    private final Window window;
    private final com.stonebreak.ui.runtime.DevDocumentOverlay devDocument =
            new com.stonebreak.ui.runtime.DevDocumentOverlay();
    private final String devScreen = System.getProperty("stonebreak.uiscreen");
    private boolean devScreenTried;
    private boolean firstRender = true;

    public FrameRenderer(Window window) {
        this.window = window;
    }

    private int width() {
        return window.width();
    }

    private int height() {
        return window.height();
    }

    public void renderFrame() {
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
        // UI data posted from the server/network threads and async action results land here,
        // once per frame on the UI thread (#289).
        com.stonebreak.ui.runtime.GameUiHost.get().drain();

        Game game = Game.getInstance();
        Renderer renderer = Game.getRenderer();
        int width = width();
        int height = height();

        syncCrosshair(game, renderer);

        // The main menu's live backdrop: the showcase world, drawn under the menu document.
        if (game.getState() == GameState.MAIN_MENU
                && com.stonebreak.ui.mainMenu.showcase.MenuShowcase.get().isRenderable()
                && resetOpenGLState()) {
            renderWorld(game, renderer);
        }

        // A state whose screen is a shipped document (the shell menus, #299) draws it here.
        boolean presented = com.stonebreak.ui.runtime.screens.StateScreens.get().paint(game.getState(), width, height);

        if (!presented) {
            renderStateScreen(game, renderer, width, height);
        }

        // The settings sheet over the main menu (in a world it is one of the modal menus).
        com.stonebreak.ui.settingsMenu.SettingsOverlay settings = game.getSettingsOverlay();
        if (settings != null && !Game.isInGameWorld()) {
            settings.render(width, height);
        }

        com.stonebreak.core.dev.Perf.begin("documents");
        renderDocumentScreens(renderer, width, height);
        com.stonebreak.core.dev.Perf.end("documents");
        renderDebugOverlay(renderer);
        if (game.getState() == GameState.MAIN_MENU) {
            com.stonebreak.ui.mainMenu.showcase.MenuShowcase.get().afterFrame(width, height);
        }
        // Closes and navigations scripts asked for this frame happen only now, after the frame was
        // drawn: nothing is torn down underneath the dispatch that asked (C4).
        com.stonebreak.ui.runtime.screens.DocumentScreenHost.get().endFrame();
    }

    /** The loading screen, the battle or the world for the in-game states. */
    private void renderStateScreen(Game game, Renderer renderer, int width, int height) {
        switch (game.getState()) {
            case LOADING -> {
                LoadingScreen loading = game.getLoadingScreen();
                if (loading != null) loading.render(width, height);
            }
            // Only their documents (StateScreens, painted above) show these states.
            case STARTUP_INTRO, MODEL_SETUP, MAIN_MENU, WORLD_SELECT, CHARACTER_CREATION, TERRAIN_MAPPER,
                 MULTIPLAYER_MENU, HOST_WORLD_SELECT, JOIN_WORLD_SCREEN -> { }
            case FOCUS_BATTLE -> renderFocusBattle(game, renderer);
            default -> renderInGame(game, renderer);
        }
    }

    /**
     * UI document screens (#297 onward) and the {@code -Dstonebreak.uidoc} developer overlay
     * (#287), bottom to top in the one stack input is also routed through. Documents their screens
     * paint ({@code ownerPaints}: every {@code PresentedDocument}) are drawn at those screens' places
     * in the frame instead, not here.
     */
    private void renderDocumentScreens(Renderer renderer, int width, int height) {
        var host = com.stonebreak.ui.runtime.screens.DocumentScreenHost.get();
        var backend = renderer == null ? null : renderer.getSkijaBackend();
        devDocument.ensureOpen(host, backend);
        openDevScreen(host);
        host.frame();
        host.render(backend, width, height, com.stonebreak.config.Settings.getInstance().getUiScale());
    }

    /**
     * {@code -Dstonebreak.uiscreen=<id>}: opens the shipped screen {@code screens/<id>.omui}
     * through the production path (activation, asset and input gates, derived graphs) once a
     * world is running, so a migration can be checked in-game before any code opens it.
     */
    private void openDevScreen(com.stonebreak.ui.runtime.screens.DocumentScreenHost host) {
        if (devScreenTried || devScreen == null || devScreen.isBlank()) {
            return;
        }
        if (!Game.isInGameWorld() && !Boolean.getBoolean("stonebreak.uiscreen.menu")) {
            return;
        }
        devScreenTried = true;
        if (host.open(devScreen, com.stonebreak.ui.runtime.screens.DocumentScreen.Options.screen()).isEmpty()) {
            logger.warn("[uiscreen] {} did not open as a document (not shipped or refused)", devScreen);
        }
    }

    // ─── In-game ──────────────────────────────────────────────────────────────

    private void renderInGame(Game game, Renderer renderer) {
        // A battle paused from its root menu (PAUSED, or STATISTICS/GLOSSARY opened from there) still
        // owns the screen: the hotbar and chat must not appear underneath the pause menu.
        if (com.stonebreak.battle.stage.FocusBattle.isActive()) {
            renderFocusBattle(game, renderer);
            return;
        }

        logFirstRender(game);

        if (!resetOpenGLState()) {
            return;
        }

        renderWorld(game, renderer);

        // Underwater tint goes down before the UI so it doesn't discolour the hotbar/menus.
        renderer.getOverlayRenderer().renderUnderwaterOverlay(game, width(), height());

        com.stonebreak.core.dev.Perf.begin("hud");
        renderGameUI(game, renderer);
        renderFullscreenMenus(game);
        renderModalMenus(game, renderer);
        com.stonebreak.core.dev.Perf.end("hud");
        // A requested Focus battle begins here: this finished field frame becomes the freeze-frame
        // its encounter transition twists away.
        com.stonebreak.battle.stage.FocusBattle.afterFieldFrame(width(), height());
    }

    /**
     * Focus battle frame: the same 3D world pass as {@link #renderInGame} (so the arena goes through
     * the identical post-processing path), then only the battle HUD. No crosshair, hotbar, chat,
     * world-space markers or underwater tint; modal menus (pause) still float on top.
     */
    private void renderFocusBattle(Game game, Renderer renderer) {
        logFirstRender(game);

        if (!resetOpenGLState()) {
            return;
        }

        renderWorld(game, renderer);

        com.stonebreak.ui.focusBattle.FocusBattleScreen battleScreen = game.getFocusBattleScreen();
        if (battleScreen != null && renderer != null) {
            // Projection x view of the live (cinematic) camera: world-anchored HUD elements follow every cut.
            // The anchors are BattleStageLayout points in absolute world coordinates, so this is the
            // absolute view matrix, not the RenderOrigin-rebased one the scene passes use — otherwise
            // every world-anchored element (target cursor, damage floaters) misses by a 64-block grid
            // step whenever the shot's eye leaves the origin's cell.
            Player player = game.getPlayer();
            org.joml.Matrix4f viewProjection = player == null ? null
                    : new org.joml.Matrix4f(renderer.getProjectionMatrix())
                            .mul(player.getCamera().getAbsoluteViewMatrix());
            com.stonebreak.battle.stage.FocusBattle.guardHud("hud render",
                    () -> battleScreen.render(width(), height(), viewProjection));
        }
        // Encounter transition (the frozen field frame twisting to white) covers scene and HUD.
        com.stonebreak.battle.stage.FocusBattle.renderEncounterTransition(width(), height());

        renderModalMenus(game, renderer);
    }

    private void logFirstRender(Game game) {
        if (firstRender) {
            logger.info("First 3D render after loading - State: {}", game.getState());
        }
    }

    /**
     * Returns the GL state to the baseline the world renderer expects. Something else may have left
     * a program, texture or buffer bound, and on rare occasions a different context current.
     *
     * @return false if the reset failed, in which case the frame must be skipped
     */
    private boolean resetOpenGLState() {
        try {
            if (!window.isContextCurrent()) {
                logger.error("CRITICAL: Wrong OpenGL context - resetting");
                window.makeContextCurrent();
                GL.createCapabilities();
            }

            if (firstRender) {
                logger.info("OpenGL Version: {}", glGetString(GL_VERSION));
            }

            glUseProgram(0);
            glBindTexture(GL_TEXTURE_2D, 0);
            glBindVertexArray(0);
            glBindBuffer(GL_ARRAY_BUFFER, 0);
            glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, 0);

            glDisable(GL_BLEND);
            glDisable(GL_SCISSOR_TEST);
            glDisable(GL_STENCIL_TEST);
            glDisable(GL_CULL_FACE);

            glEnable(GL_DEPTH_TEST);
            glDepthFunc(GL_LESS);
            glDepthMask(true);

            int error = glGetError();
            if (error != GL_NO_ERROR && firstRender) {
                logger.error("Error after complete state reset: 0x{}", Integer.toHexString(error));
            }

            firstRender = false;
            return true;
        } catch (Exception e) {
            logger.error("Exception during OpenGL state reset", e);
            return false;
        }
    }

    private void renderWorld(Game game, Renderer renderer) {
        try {
            World world = game.getWorld();
            Player player = game.getPlayer();
            if (world != null && player != null) {
                renderer.renderWorld(world, player, game.getTotalTimeElapsed());
            }
        } catch (Exception e) {
            logRenderCrash(game, e);
            throw new RuntimeException("Render crash - see " + CRASH_LOG, e);
        }
    }

    private static void logRenderCrash(Game game, Exception e) {
        World world = game.getWorld();
        Player player = game.getPlayer();
        String position = player != null
                ? player.getPosition().x + ", " + player.getPosition().y + ", " + player.getPosition().z
                : "null";
        String chunks = world != null ? String.valueOf(world.getLoadedChunkCount()) : "null";
        long usedMb = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1024 / 1024;

        logger.error("CRITICAL CRASH in renderWorld() - state={} player={} chunks={} memory={}MB",
                game.getState(), position, chunks, usedMb, e);

        try (FileWriter log = new FileWriter(CRASH_LOG, true)) {
            log.write("=== CRASH LOG " + LocalDateTime.now() + " ===\n");
            log.write("State: " + game.getState() + "\n");
            log.write("Player: " + position + "\n");
            log.write("Chunks: " + chunks + "\n");
            log.write("Memory: " + usedMb + "MB\n");
            log.write("Exception: " + e.getMessage() + "\n");
            log.write("Stack trace: " + Arrays.toString(e.getStackTrace()) + "\n\n");
        } catch (IOException logFailure) {
            logger.error("Failed to write crash log", logFailure);
        }
    }

    // ─── HUD and menu layers ──────────────────────────────────────────────────

    private void renderGameUI(Game game, Renderer renderer) {
        if (renderer == null) {
            return;
        }

        if (HUD_STATES.contains(game.getState())) {
            renderCrosshair(game, renderer);
            if (!hudHidden(game)) {
                renderInventoryAndHotbar(game);
            }
            if (chatShown(game)) {
                renderChat(game, renderer);
            }
        }

        if (game.getState() == GameState.PLAYING && !hudHidden(game)) {
            renderWorldSpaceHud(renderer);
        }

        // The recipe book is an overlay, not a fullscreen menu.
        if (game.getState() == GameState.RECIPE_BOOK_UI) {
            RecipeScreen recipeScreen = game.getRecipeBookScreen();
            if (recipeScreen != null && recipeScreen.isVisible()) {
                recipeScreen.render();
            }
        }

        renderActivePauseMenu(game);
    }

    /** Markers and tags anchored to world positions, projected through the player's view. */
    private void renderWorldSpaceHud(Renderer renderer) {
        Player player = Game.getPlayer();
        if (player == null) {
            return;
        }
        // advanced on the render path, so numbers freeze outside PLAYING
        DamageNumbers.getInstance().update(Game.getDeltaTime());
        renderer.getUIRenderer().getWorldHud().render(renderer.getProjectionMatrix(), player.getViewMatrix(),
                width(), height());
    }

    private void renderCrosshair(Game game, Renderer renderer) {
        if (crosshairShown(game)) {
            renderer.getUIRenderer().renderCrosshair(width(), height());
        }
    }

    /** PLAYING with no container screen open: where the crosshair is drawn. */
    private static boolean crosshairShown(Game game) {
        if (game.getState() != GameState.PLAYING || hudHidden(game)) {
            return false;
        }
        InventoryScreen inventory = game.getInventoryScreen();
        WorkbenchScreen workbench = game.getWorkbenchScreen();
        FurnaceScreen furnace = game.getFurnaceScreen();
        com.stonebreak.ui.chest.ChestScreen chest = game.getChestScreen();
        return !((inventory != null && inventory.isVisible())
                || (workbench != null && workbench.isVisible())
                || (furnace != null && furnace.isVisible())
                || (chest != null && chest.isVisible()));
    }

    /**
     * The crosshair, world HUD and chat documents open and close with their visibility, in every
     * state (#301): the crosshair in PLAYING with no container screen, the world HUD in PLAYING.
     */
    private static void syncCrosshair(Game game, Renderer renderer) {
        if (renderer != null && renderer.getUIRenderer() != null) {
            renderer.getUIRenderer().getCrosshair().sync(crosshairShown(game));
            renderer.getUIRenderer().getWorldHud().sync(game.getState() == GameState.PLAYING && Game.getPlayer() != null
                    && !hudHidden(game));
            renderer.getUIRenderer().getChatDocument().sync(HUD_STATES.contains(game.getState())
                    && game.getChatSystem() != null && chatShown(game));
        }
    }

    /**
     * F1 hides the HUD while PLAYING. The in-game screens (inventory, character sheet, containers,
     * recipe book) and menus are their own states and keep their hotbar and chat.
     */
    private static boolean hudHidden(Game game) {
        return Game.isHudHidden() && game.getState() == GameState.PLAYING;
    }

    /** Chat follows the HUD, except that a chat the player opened always shows. */
    private static boolean chatShown(Game game) {
        ChatSystem chat = game.getChatSystem();
        return !hudHidden(game) || (chat != null && chat.isOpen());
    }

    private void renderInventoryAndHotbar(Game game) {
        InventoryScreen inventory = game.getInventoryScreen();
        CharacterScreen characterScreen = game.getCharacterScreen();
        GameState state = game.getState();
        int width = width();
        int height = height();

        // The recipe book takes the foreground; draw only the hotbar underneath.
        if (state == GameState.RECIPE_BOOK_UI) {
            if (inventory != null) {
                inventory.renderHotbar(width, height);
            }
            return;
        }

        // Furnace and workbench are drawn exclusively by renderFullscreenMenus.
        if (state == GameState.FURNACE_UI || state == GameState.WORKBENCH_UI || state == GameState.CHEST_UI
                || state == GameState.RUNES_UI) {
            return;
        }

        if (state == GameState.CHARACTER_SHEET_UI && characterScreen != null && characterScreen.isVisible()) {
            // The Talents tab of the shared window: like the Character tab (the inventory), no HUD hotbar under it.
            characterScreen.render(width, height);
        } else if (inventory != null) {
            if (inventory.isVisible()) {
                inventory.render(width, height);
            } else {
                inventory.renderHotbar(width, height);
            }
        }
    }

    private void renderChat(Game game, Renderer renderer) {
        ChatSystem chatSystem = game.getChatSystem();
        if (chatSystem != null) {
            renderer.renderChat(chatSystem, width(), height());
        }
    }

    private void renderActivePauseMenu(Game game) {
        if (game.getState() != GameState.PLAYING && game.getState() != GameState.PAUSED) {
            return;
        }
        PauseMenu pauseMenu = game.getPauseMenu();
        if (pauseMenu != null && pauseMenu.isVisible()) {
            pauseMenu.render(width(), height());
        }
    }

    private void renderFullscreenMenus(Game game) {
        if (game.getState() == GameState.WORKBENCH_UI) {
            WorkbenchScreen workbench = game.getWorkbenchScreen();
            if (workbench != null && workbench.isVisible()) {
                workbench.render();
            }
        }
        if (game.getState() == GameState.FURNACE_UI) {
            FurnaceScreen furnace = game.getFurnaceScreen();
            if (furnace != null && furnace.isVisible()) {
                furnace.render();
            }
        }
        if (game.getState() == GameState.CHEST_UI) {
            com.stonebreak.ui.chest.ChestScreen chest = game.getChestScreen();
            if (chest != null && chest.isVisible()) {
                chest.render();
            }
        }
        if (game.getState() == GameState.RUNES_UI) {
            com.stonebreak.ui.runes.RuneScreen runes = game.getRuneScreen();
            if (runes != null && runes.isVisible()) {
                runes.render();
            }
        }
    }

    /**
     * Menus that float above the world in any in-game state, plus the pause menu's depth curtain. They paint in
     * the order their documents opened (the input stack's), so the menu that takes the clicks is the one on top:
     * the pause menu (and the statistics or glossary opened from it) over a death screen when paused while dead,
     * the death screen over the pause menu when the player dies while paused online.
     */
    private void renderModalMenus(Game game, Renderer renderer) {
        if (renderer == null) {
            return;
        }
        int width = width();
        int height = height();
        java.util.List<ModalMenu> menus = new java.util.ArrayList<>(4);

        PauseMenu pauseMenu = game.getPauseMenu();
        if (pauseMenu != null && pauseMenu.isVisible()) {
            menus.add(new ModalMenu(com.stonebreak.ui.pauseMenu.PauseDocument.ID,
                    () -> pauseMenu.render(width, height)));
        }
        com.stonebreak.ui.settingsMenu.SettingsOverlay settings = game.getSettingsOverlay();
        if (settings != null) {
            settings.tick();
            if (settings.isShowing()) {
                menus.add(new ModalMenu(com.stonebreak.ui.settingsMenu.SettingsOverlay.DOCUMENT_ID,
                        () -> settings.render(width, height)));
            }
        }
        StatisticsScreen statistics = game.getStatisticsScreen();
        if (statistics != null && statistics.isVisible()) {
            menus.add(new ModalMenu(StatisticsScreen.DOCUMENT_ID, () -> statistics.render(width, height)));
        }
        GlossaryScreen glossary = game.getGlossaryScreen();
        if (glossary != null && glossary.isVisible()) {
            menus.add(new ModalMenu(GlossaryScreen.DOCUMENT_ID, () -> glossary.render(width, height)));
        }
        DeathMenu deathMenu = game.getDeathMenu();
        if (deathMenu != null && deathMenu.isVisible()) {
            menus.add(new ModalMenu(DeathMenu.DOCUMENT_ID, () -> deathMenu.render(width, height)));
        }
        com.stonebreak.ui.saveChanges.SaveChangesDialog saveDialog = game.getSaveChangesDialog();
        if (saveDialog != null && saveDialog.isVisible()) {
            menus.add(new ModalMenu(com.stonebreak.ui.saveChanges.SaveChangesDialog.DOCUMENT_ID,
                    () -> saveDialog.render(width, height)));
        }

        com.stonebreak.ui.runtime.screens.DocumentScreenHost host = com.stonebreak.ui.runtime.screens.DocumentScreenHost.get();
        menus.sort(java.util.Comparator.comparingInt(m -> host.stackIndex(m.id()))); // stable: ties keep this order
        menus.forEach(m -> m.paint().run());
    }

    /** One modal menu: its document id and how its owner paints it. */
    private record ModalMenu(String id, Runnable paint) {
    }

    private void renderDebugOverlay(Renderer renderer) {
        DebugOverlay debugOverlay = Game.getDebugOverlay();
        if (debugOverlay != null) {
            debugOverlay.sync(); // its document opens and closes with F3 (#301)
        }
        if (debugOverlay == null || !debugOverlay.isVisible()) {
            return;
        }
        debugOverlay.renderWireframes(renderer);
        if (renderer != null) {
            // All debug panels (left RAM/VRAM + right debug info) are one document.
            debugOverlay.renderResourcePanels(width(), height());
        }
    }

}
