package com.stonebreak.core;

import java.util.concurrent.*;

import com.stonebreak.rendering.textures.BlockTextureArray;
import com.openmason.engine.audio.SoundSystem;
import com.stonebreak.audio.*;
import com.stonebreak.blocks.*;
import com.stonebreak.core.cheats.CheatState;
import com.stonebreak.core.services.GameServices;
import com.stonebreak.core.world.WorldSession;
import com.stonebreak.crafting.*;
import com.stonebreak.input.*;
import com.stonebreak.items.*;
import com.stonebreak.player.*;
import com.stonebreak.rendering.*;
import com.stonebreak.ui.*;
import com.stonebreak.ui.chat.ChatSystem;
import com.stonebreak.ui.DeathMenu;
import com.stonebreak.rpg.CharacterPanelTab;
import com.stonebreak.ui.characterScreen.CharacterScreen;
import com.stonebreak.ui.inventoryScreen.InventoryScreen;
import com.stonebreak.ui.recipeScreen.RecipeScreen;
import com.stonebreak.ui.workbench.WorkbenchScreen;
import com.stonebreak.ui.furnace.FurnaceScreen;
import com.stonebreak.ui.settingsMenu.SettingsMenu;
import com.stonebreak.ui.characterCreation.CharacterCreationScreen;
import com.stonebreak.ui.startupIntro.SonarArtsIntroScreen;
import com.stonebreak.ui.terrainMapper.TerrainMapperScreen;
import com.stonebreak.ui.worldSelect.WorldSelectScreen;
import com.stonebreak.util.*;
import com.stonebreak.world.*;
import com.stonebreak.world.save.SaveService;
import com.stonebreak.world.save.model.WorldData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Central class for accessing game state and resources.
 */
public class Game {

    private static final Logger logger = LoggerFactory.getLogger(Game.class);

    // Singleton instance
    private static Game instance;
    
    // Game components
    /** Subsystem registry backing every {@code getX()} accessor; see {@link GameServices}. */
    private final GameServices services = new GameServices();
    /** Current world name/seed/data/save-service bookkeeping; see {@link WorldSession}. */
    private final WorldSession worldSession = new WorldSession();
    /** Every UI screen; see {@link com.stonebreak.core.screens.GameScreens}. */
    private final com.stonebreak.core.screens.GameScreens screens =
            new com.stonebreak.core.screens.GameScreens();
    private final ExecutorService worldUpdateExecutor = Executors.newSingleThreadExecutor();
    private final Thread mainThread = Thread.currentThread();
    private final java.util.Queue<Runnable> mainThreadTasks = new java.util.concurrent.ConcurrentLinkedQueue<>();

    // NOTE: mob spawning is server-authoritative — the sole EntitySpawner lives on the
    // ServerLevel (two-world model). The local client world is render-only and never spawns.

    // Game state
    private final com.stonebreak.core.state.GameStateController stateController =
            new com.stonebreak.core.state.GameStateController(this);
    private float deltaTime;
    private float totalTimeElapsed = 0.0f; // Added to track total time for animations
    private final com.stonebreak.core.loop.GameLoop gameLoop =
            new com.stonebreak.core.loop.GameLoop(this, worldUpdateExecutor);
    private final com.stonebreak.core.world.WorldLifecycle worldLifecycle =
            new com.stonebreak.core.world.WorldLifecycle(this);
    /** Builds the streamed client render world; see its docs for the generation-stamp rules. */
    private final com.stonebreak.core.world.ClientWorldBuilder clientWorldBuilder =
            new com.stonebreak.core.world.ClientWorldBuilder(this, worldLifecycle);


    // Cheat system
    private final CheatState cheats = new CheatState(
        com.stonebreak.network.MultiplayerSession::requestServerCheatsSet);

    // Window dimensions and handle
    private com.openmason.engine.platform.window.Window window;
    private int windowWidth;
    private int windowHeight;

    /**
     * Private constructor for singleton pattern.
     */
    private Game() {
    }
    
    /**
     * Gets the singleton instance.
     * No synchronization needed: always created on the main thread during startup,
     * before any background threads are spawned. Post-init access is read-only.
     */
    public static Game getInstance() {
        if (instance == null) {
            instance = new Game();
        }
        return instance;
    }

    /**
     * Runs {@code task} immediately if called from the main thread, or queues
     * it to execute at the start of the next {@link #update()} call otherwise.
     * Use this to defer OpenGL operations that originate on background threads.
     */
    public void runOnMainThread(Runnable task) {
        if (Thread.currentThread() == mainThread) {
            task.run();
        } else {
            mainThreadTasks.offer(task);
        }
    }

    /** True on the thread that runs the game loop (and owns GL and the FX runtime). */
    public boolean isMainThread() {
        return Thread.currentThread() == mainThread;
    }

    /**
     * Initializes core game components that don't require a world or player.
     * This includes renderer, sound system, UI components, and basic systems.
     */
    public void initCoreComponents(Renderer renderer, BlockTextureArray textureAtlas, InputHandler inputHandler,
                                   com.openmason.engine.platform.window.Window window) {
        this.window = window;
        // Terrain model setup (environment install + GPU kernel compile) runs in the background from the
        // very start, under the intro; the setup screen after the intro shows it if it still has work.
        com.stonebreak.world.generation.diffusion.tgmpipe.ModelSetup.getInstance().start();
        services.setRenderer(renderer);
        services.setTextureAtlas(textureAtlas);
        services.setInputHandler(inputHandler);

        services.setMouseCaptureManager(new MouseCaptureManager(window));

        // Audio comes up BEFORE the screens: the startup intro registers its sonar sound from
        // its constructor, and a sound loaded before the engine starts is skipped (silent).
        SoundSystem soundSystem = SoundSystem.getInstance();
        services.setSoundSystem(soundSystem);
        com.stonebreak.core.bootstrap.GameBootstrap.configureSoundSystem(soundSystem);
        com.stonebreak.audio.MusicManager musicManager = new com.stonebreak.audio.MusicManager(soundSystem);
        musicManager.setVolume(com.stonebreak.config.Settings.getInstance().getMusicVolume());
        musicManager.setEnabled(com.stonebreak.config.Settings.getInstance().getMusicEnabled());
        services.setMusicManager(musicManager);

        screens.createShellScreens(renderer);

        initializeCrosshairSettings();

        services.setCraftingManager(new CraftingManager());
        services.setSmeltingManager(new SmeltingManager());
        initializeSmeltingRecipes();
        initializeCraftingRecipes();
        // Furnace registries are PER-WORLD now (each World constructs its own with this
        // smelting manager); getFurnaceRegistry() delegates to the current world.

        ChatSystem chatSystem = new ChatSystem();
        chatSystem.addMessage("Welcome to Stonebreak!", new float[]{1.0f, 1.0f, 0.0f, 1.0f});
        services.setChatSystem(chatSystem);
        // UI scripting and layout have no fallback (#292): hand-shake at launch and say so in-game.
        for (String problem : com.openmason.engine.ui.script.UiNativeHealth.check().problems()) {
            chatSystem.addMessage(problem + " - reinstall Open Mason with its natives: scripts/openmason-local.sh",
                new float[]{1.0f, 0.35f, 0.35f, 1.0f});
        }

        services.setSoundEmitterManager(new com.openmason.engine.audio.emitters.SoundEmitterManager());

        services.setMemoryLeakDetector(com.stonebreak.core.bootstrap.GameBootstrap.startMemoryLeakDetection());
        services.setDebugOverlay(com.stonebreak.core.bootstrap.GameBootstrap.createDebugOverlay());
        com.stonebreak.core.bootstrap.GameBootstrap.initializeEntityAssets();
        com.stonebreak.core.bootstrap.GameBootstrap.configureEngine(renderer.getBlockTextureArray(), renderer);

        // Mount the settings-persisted cosmetic hat (Looks tab) on the local
        // player's hat socket — a static attachment that outlives world loads.
        com.stonebreak.player.PlayerLooks.applySelectedAppearance();

        logger.debug("[STARTUP] Core components initialized (no world/player yet)");
    }

    /**
     * Initializes components that require a world and player.
     * This should be called when a world is created/loaded.
     *
     * NOTE: MmsAPI must be initialized BEFORE World is created (World constructor depends on it).
     * NOTE: World reference is automatically set in MmsAPI during World construction via createMeshPipeline().
     */
    public void initWorldComponents(World world, Player player) {
        services.setWorld(world);
        services.setPlayer(player);

        Renderer renderer = services.renderer();
        com.stonebreak.core.bootstrap.GameBootstrap.ensureMmsApiInitialized(renderer.getBlockTextureArray(), world);
        com.stonebreak.core.bootstrap.GameBootstrap.reinitializeSaveService(
                worldSession.saveService(), worldSession.currentWorldData(), player, world);

        // Apply character creation stats to the new player if a creation session was active.
        CharacterCreationScreen creationScreen = screens.characterCreationScreen();
        if (creationScreen != null) {
            com.stonebreak.player.CharacterStats pending = creationScreen.getCharacterStats();
            com.stonebreak.player.CharacterStats live = player.getCharacterStats();
            live.restore(
                pending.getSelectedClassId(),
                new java.util.ArrayList<>(pending.getClassInvestmentOrder()),
                new java.util.HashMap<>(pending.getSpentAbilityCp()),
                new java.util.HashMap<>(pending.getSkillLevels()),
                new java.util.HashSet<>(pending.getAcquiredFeatIds()),
                pending.getRemainingCp(),
                pending.getRemainingSkillPoints(),
                pending.getRemainingFeatPoints(),
                pending.getAbilityScores(),
                pending.getRemainingAp(),
                pending.getLevel(),
                pending.getXp()
            );
            live.setSelectedBackground(pending.getSelectedBackground());
        }

        // Set camera for mouse capture system
        MouseCaptureManager mouseCaptureManager = services.mouseCaptureManager();
        if (mouseCaptureManager != null && player != null) {
            mouseCaptureManager.setCamera(player.getCamera());
        }

        // Initialize the client-side entity system. This EntityManager holds network-shadow
        // entities streamed from the server; it owns no spawner (spawning is server-authoritative,
        // driven by ServerLevel's EntitySpawner — the single source of truth).
        com.stonebreak.mobs.entities.EntityManager entityManager =
                new com.stonebreak.mobs.entities.EntityManager(world);
        services.setEntityManager(entityManager);
        world.setEntityManager(entityManager);
        System.out.println("Client entity system initialized (network shadows).");

        // Note: TimeOfDay initialization is handled during world loading/generation
        // For new worlds: Set to NOON in performInitialWorldGeneration()
        // For existing worlds: Loaded from save data in performWorldLoadingOrGeneration()
        // This ensures default time is only applied to NEW worlds, not existing ones

        screens.createWorldScreens(this, player, renderer, services.inputHandler(),
                services.craftingManager(), services.smeltingManager());
        // Surface a tooltip for whatever is already selected in the hotbar.
        InventoryScreen inventory = screens.inventoryScreen();
        if (inventory != null) {
            ItemStack selected = player.getInventory()
                    .getHotbarSlot(player.getInventory().getSelectedHotbarSlotIndex());
            if (selected != null && !selected.isEmpty() && selected.getItem() instanceof BlockType blockType) {
                inventory.displayHotbarItemTooltip(blockType);
            }
        }

        // Initialize player sounds (game-side binding over the engine SoundSystem)
        services.setPlayerSounds(new PlayerSounds(world));
        System.out.println("Player sound system initialized");

        System.out.println("[WORLD-CREATION] World components initialized for new world");
    }

    /**
     * Initializes all crafting recipes by harvesting them from registered SBO files.
     */
    private void initializeCraftingRecipes() {
        com.stonebreak.crafting.RecipeLoader.loadFromSBOs(services.craftingManager());
    }

    /**
     * Registers smelting recipes and fuel sources by harvesting them from
     * registered SBO files. Mirrors {@link #initializeCraftingRecipes()}.
     */
    private void initializeSmeltingRecipes() {
        com.stonebreak.crafting.SmeltingRecipeLoader.loadFromSBOs(services.smeltingManager());
    }


    
    /**
     * Applies saved crosshair settings. Delegates to
     * {@link com.stonebreak.core.bootstrap.CrosshairConfigurator}.
     */
    private void initializeCrosshairSettings() {
        com.stonebreak.core.bootstrap.CrosshairConfigurator.apply(services.renderer());
    }

    /**
     * Per-frame tick: takes the frame delta (the engine {@code FrameLoop} measures it and clamps it
     * to 0.1 s, #96), accumulates total time, then delegates to
     * {@link com.stonebreak.core.loop.GameLoop#tick(float)}.
     */
    public void update(float dt) {
        deltaTime = dt;
        totalTimeElapsed += deltaTime;

        Runnable task;
        while ((task = mainThreadTasks.poll()) != null) {
            task.run();
        }

        gameLoop.tick(deltaTime);
    }

    /**
     * Sets the window dimensions.
     */
    public void setWindowDimensions(int width, int height) {
        this.windowWidth = width;
        this.windowHeight = height;
    }

    /**
     * Gets the window width.
     */
    public static int getWindowWidth() {
        return getInstance().windowWidth;
    }

    /**
     * Gets the window height.
     */
    public static int getWindowHeight() {
        return getInstance().windowHeight;
    }

    /**
     * The game window (engine platform layer, #96), or null before startup.
     */
    public com.openmason.engine.platform.window.Window getWindow() {
        return window;
    }

    /**
     * Gets the time between frames.
     */
    public static float getDeltaTime() {
        return getInstance().deltaTime;
    }

    /**
     * Sets the delta time for testing purposes only.
     * This allows unit tests to simulate different frame times.
     * WARNING: Only use this in unit tests!
     *
     * @param testDeltaTime Delta time to use for testing
     */
    public static void setDeltaTimeForTesting(float testDeltaTime) {
        if (instance != null) {
            instance.deltaTime = testDeltaTime;
        }
    }

    /**
     * Gets the total time elapsed since the game started.
     * @return Total time elapsed in seconds.
     */
    public float getTotalTimeElapsed() {
        return totalTimeElapsed;
    }
    
    /**
     * Gets the world.
     */
    public static World getWorld() {
        var battle = com.stonebreak.battletest.BattleTestSession.current();
        return battle != null ? battle.world() : getInstance().services.world();
    }
    
    /**
     * Gets the player.
     */
    public static Player getPlayer() {
        return getInstance().services.player();
    }
    
    /**
     * Gets the renderer.
     */
    public static Renderer getRenderer() {
        return getInstance().services.renderer();
    }
    
    /**
     * Gets the entity manager.
     */
    public static com.stonebreak.mobs.entities.EntityManager getEntityManager() {
        var battle = com.stonebreak.battletest.BattleTestSession.current();
        return battle != null ? battle.entities() : getInstance().services.entityManager();
    }


    /**
     * Gets the time of day system.
     */
    public static TimeOfDay getTimeOfDay() {
        var battle = com.stonebreak.battletest.BattleTestSession.current();
        return battle != null ? battle.time() : getInstance().services.timeOfDay();
    }

    /** The client's synced weather (clouds, rain); null before a world is joined. */
    public static com.stonebreak.world.weather.ClientWeather getWeather() {
        return getInstance().services.weather();
    }

    /** Delegates to {@link com.stonebreak.core.state.GameStateController#togglePauseMenu()}. */
    public void togglePauseMenu() {
        stateController.togglePauseMenu();
    }

    public void openStatisticsScreen()  { stateController.openStatisticsScreen(); }
    public void closeStatisticsScreen() { stateController.closeStatisticsScreen(); }
    public void openGlossaryScreen()  { stateController.openGlossaryScreen(); }
    public void closeGlossaryScreen() { stateController.closeGlossaryScreen(); }

    public com.stonebreak.core.state.GameStateController getStateController() { return stateController; }

    /** Checks if the game is paused. */
    public boolean isPaused() {
        return stateController.isPaused();
    }
    
    /**
     * Gets the pause menu.
     */
    public PauseMenu getPauseMenu() {
        return screens.pauseMenu();
    }

    /** Gets the "Save changes?" confirmation dialog for the inventory/character sheet. */
    public com.stonebreak.ui.saveChanges.SaveChangesDialog getSaveChangesDialog() {
        return screens.saveChangesDialog();
    }

    /** Commits the inventory session's point allocations (Save changes? → Yes). */
    public void confirmSaveChanges() {
        stateController.confirmSaveChanges();
    }

    /** Discards the inventory session's point allocations (Save changes? → No). */
    public void confirmDiscardChanges() {
        stateController.confirmDiscardChanges();
    }

    /** Dismisses the "Save changes?" dialog without leaving the panel. */
    public void cancelSaveChanges() {
        stateController.cancelSaveChanges();
    }

    public com.stonebreak.ui.statisticsScreen.StatisticsScreen getStatisticsScreen() {
        return screens.statisticsScreen();
    }

    public com.stonebreak.ui.glossaryScreen.GlossaryScreen getGlossaryScreen() {
        return screens.glossaryScreen();
    }

    /**
     * Gets the death menu.
     */
    public DeathMenu getDeathMenu() {
        return screens.deathMenu();
    }

    /**
     * Gets the inventory screen.
     */
    public InventoryScreen getInventoryScreen() {
        return screens.inventoryScreen();
    }

    /**
     * Gets the workbench screen.
     */
    public WorkbenchScreen getWorkbenchScreen() {
        return screens.workbenchScreen();
    }

    /**
     * Gets the furnace screen.
     */
    public FurnaceScreen getFurnaceScreen() {
        return screens.furnaceScreen();
    }

    /** The chest screen. */
    public com.stonebreak.ui.chest.ChestScreen getChestScreen() {
        return screens.chestScreen();
    }

    public com.stonebreak.ui.runes.RuneScreen getRuneScreen() {
        return screens.runeScreen();
    }

    /** The Focus battle HUD screen (shell screen; bound per encounter by the battle coordinator). */
    public com.stonebreak.ui.focusBattle.FocusBattleScreen getFocusBattleScreen() {
        return screens.focusBattleScreen();
    }

    /**
     * Gets the smelting manager.
     */
    public SmeltingManager getSmeltingManager() {
        return services.smeltingManager();
    }

    /**
     * The CURRENT world's furnace registry (per-world since the two-world furnace split),
     * or null before a world exists. On a client render world this is the display registry
     * fed by server echoes; the smelting registry lives on the headless server world.
     */
    public com.stonebreak.blocks.furnace.FurnaceStateRegistry getFurnaceRegistry() {
        World w = getWorld();
        return w != null ? w.getFurnaceRegistry() : null;
    }

    /** The CURRENT world's crafting-table grids (per-world, like {@link #getFurnaceRegistry()}). */
    public com.stonebreak.blocks.workbench.WorkbenchStateRegistry getWorkbenchRegistry() {
        World w = getWorld();
        return w != null ? w.getWorkbenchRegistry() : null;
    }
    
    /**
     * Gets the input handler.
     */
    public InputHandler getInputHandler() {
       return services.inputHandler();
   }

   /**
     * Gets the mouse capture manager.
     */
    public MouseCaptureManager getMouseCaptureManager() {
        return services.mouseCaptureManager();
    }

    /** Delegates to {@link com.stonebreak.core.state.GameStateController#toggleInventoryScreen()}. */
    public void toggleInventoryScreen() {
        stateController.toggleInventoryScreen();
    }

    /**
     * Gets the character screen.
     */
    public CharacterScreen getCharacterScreen() {
        return screens.characterScreen();
    }

    /** Delegates to {@link com.stonebreak.core.state.GameStateController#toggleCharacterScreen()}. */
    public void toggleCharacterScreen() {
        stateController.toggleCharacterScreen();
    }

    /** Switches from the character sheet to the inventory without a save prompt. */
    public void switchToInventory() {
        stateController.switchToInventory();
    }

    /** Switches from the inventory to the character sheet without a save prompt. */
    public void switchToCharacter() {
        stateController.switchToCharacter();
    }

    /** Switches from the inventory to the character sheet at the given tab. */
    public void switchToCharacter(com.stonebreak.rpg.CharacterPanelTab tab) {
        stateController.switchToCharacter(tab);
    }

    /** Opens the character screen at the given tab. */
    public void openCharacterTab(CharacterPanelTab tab) {
        stateController.openCharacterTab(tab);
    }

    /** Gets the current game state. */
    public GameState getState() {
        return stateController.getState();
    }

    /** Sets the current game state. */
    public void setState(GameState state) {
        stateController.setState(state);
    }

    /** Gets the previous game state. */
    public GameState getPreviousGameState() {
        return stateController.getPreviousGameState();
    }
    
    /**
     * Gets the recipe book screen.
     */
    public RecipeScreen getRecipeBookScreen() {
        return screens.recipeScreen();
    }

    /**
     * Gets the main menu.
     */
    public MainMenu getMainMenu() {
        return screens.mainMenu();
    }
    
    /**
     * Gets the settings menu.
     */
    /** The settings sheet's overlay (over the main menu or the pause menu); null before the screens exist. */
    public com.stonebreak.ui.settingsMenu.SettingsOverlay getSettingsOverlay() {
        return screens.settingsOverlay();
    }

    public SettingsMenu getSettingsMenu() {
        return screens.settingsMenu();
    }

    public com.stonebreak.ui.multiplayerMenu.HostWorldScreen getHostWorldScreen() {
        return screens.hostWorldScreen();
    }

    public com.stonebreak.ui.multiplayerMenu.JoinWorldScreen getJoinWorldScreen() {
        return screens.joinWorldScreen();
    }
    
    /**
     * Gets the UI renderer.
     */
    public com.stonebreak.rendering.UI.UIRenderer getUIRenderer() {
        Renderer renderer = services.renderer();
        return renderer != null ? renderer.getUIRenderer() : null;
    }
    
    /**
     * Gets the sound system.
     */
    public static SoundSystem getSoundSystem() {
        return getInstance().services.soundSystem();
    }

    /**
     * Gets the player sound binding (footstep selection). May be null before a world is loaded.
     */
    public static PlayerSounds getPlayerSounds() {
        return getInstance().services.playerSounds();
    }

    /**
     * Gets the chat system.
     */
    public ChatSystem getChatSystem() {
        return services.chatSystem();
    }

    /**
     * Gets the crafting manager.
     */
    public static CraftingManager getCraftingManager() {
        return getInstance().services.craftingManager();
    }

    /**
     * Gets the sound emitter manager.
     */
    public static com.openmason.engine.audio.emitters.SoundEmitterManager getSoundEmitterManager() {
        return getInstance().services.soundEmitterManager();
    }

    /**
     * Gets the background music manager.
     */
    public static com.stonebreak.audio.MusicManager getMusicManager() {
        return getInstance().services.musicManager();
    }

    /**
     * Gets the game's texture atlas.
     * This assumes the texture atlas is loaded and available via the Renderer.
     * @return The BlockTextureArray object, or null if not available.
     */
    public BlockTextureArray getBlockTextureArray() {
        return services.textureAtlas();
    }

    /** Delegates to {@link com.stonebreak.core.state.GameStateController#openWorkbenchScreen(com.openmason.engine.util.BlockPos)}. */
    public void openWorkbenchScreen(com.openmason.engine.util.BlockPos pos) {
        stateController.openWorkbenchScreen(pos);
    }

    /** Delegates to {@link com.stonebreak.core.state.GameStateController#openRecipeBookScreen()}. */
    public void openRecipeBookScreen() {
        stateController.openRecipeBookScreen();
    }

    /** Delegates to {@link com.stonebreak.core.state.GameStateController#closeRecipeBookScreen()}. */
    public void closeRecipeBookScreen() {
        stateController.closeRecipeBookScreen();
    }

    /** Delegates to {@link com.stonebreak.core.state.GameStateController#closeWorkbenchScreen()}. */
    public void closeWorkbenchScreen() {
        stateController.closeWorkbenchScreen();
    }

    /** Delegates to {@link com.stonebreak.core.state.GameStateController#openFurnaceScreen(com.openmason.engine.util.BlockPos)}. */
    public void openFurnaceScreen(com.openmason.engine.util.BlockPos pos) {
        stateController.openFurnaceScreen(pos);
    }

    /** Delegates to {@link com.stonebreak.core.state.GameStateController#closeFurnaceScreen()}. */
    public void closeFurnaceScreen() {
        stateController.closeFurnaceScreen();
    }

    /** Delegates to {@link com.stonebreak.core.state.GameStateController#openChestScreen(com.openmason.engine.util.BlockPos)}. */
    public void openChestScreen(com.openmason.engine.util.BlockPos pos) {
        stateController.openChestScreen(pos);
    }

    /** Delegates to {@link com.stonebreak.core.state.GameStateController#closeChestScreen()}. */
    public void closeChestScreen() {
        stateController.closeChestScreen();
    }

    /** Delegates to {@link com.stonebreak.core.state.GameStateController#openRuneScreen}. */
    public void openRuneScreen(com.stonebreak.ui.runes.RuneScreenController.Source source) {
        stateController.openRuneScreen(source);
    }

    /** Delegates to {@link com.stonebreak.core.state.GameStateController#closeRuneScreen()}. */
    public void closeRuneScreen() {
        stateController.closeRuneScreen();
    }

    /** Delegates to {@link com.stonebreak.core.state.GameStateController#openFocusBattle()}. */
    public void openFocusBattle() {
        stateController.openFocusBattle();
    }

    /** Delegates to {@link com.stonebreak.core.state.GameStateController#closeFocusBattle()}. */
    public void closeFocusBattle() {
        stateController.closeFocusBattle();
    }
    
    /**
     * Cleanup game resources. Delegates to
     * {@link com.stonebreak.core.lifecycle.GameShutdown#shutdown(Game, java.util.concurrent.ExecutorService)}.
     */
    public void cleanup() {
        com.stonebreak.core.lifecycle.GameShutdown.shutdown(this, worldUpdateExecutor);
    }

    /** Delegates to {@link com.stonebreak.core.world.WorldLifecycle#resetWorld()}. */
    public void resetWorld() {
        worldLifecycle.resetWorld();
    }

    /** Delegates to {@link com.stonebreak.core.world.WorldLifecycle#leaveToMenu()}. */
    public void leaveWorldToMenu() {
        worldLifecycle.leaveToMenu();
    }

    /** Delegates to {@link com.stonebreak.core.diagnostics.GameDiagnostics#displayDebugInfo()}. */
    public static void displayDebugInfo() {
        com.stonebreak.core.diagnostics.GameDiagnostics.displayDebugInfo();
    }

    /** Delegates to {@link com.stonebreak.core.diagnostics.GameDiagnostics#logDetailedMemoryInfo(String)}. */
    public static void logDetailedMemoryInfo(String context) {
        com.stonebreak.core.diagnostics.GameDiagnostics.logDetailedMemoryInfo(context);
    }

    /** Delegates to {@link com.stonebreak.core.diagnostics.GameDiagnostics#forceGCAndReport(String)}. */
    public static void forceGCAndReport(String context) {
        com.stonebreak.core.diagnostics.GameDiagnostics.forceGCAndReport(context);
    }

    /** Delegates to {@link com.stonebreak.core.diagnostics.GameDiagnostics#reportAllocations()}. */
    public static void reportAllocations() {
        com.stonebreak.core.diagnostics.GameDiagnostics.reportAllocations();
    }

    /** Delegates to {@link com.stonebreak.core.diagnostics.GameDiagnostics#printDetailedMemoryProfile()}. */
    public static void printDetailedMemoryProfile() {
        com.stonebreak.core.diagnostics.GameDiagnostics.printDetailedMemoryProfile();
    }
    
    /** Delegates to {@link CheatState#setEnabled(boolean)}. */
    public void setCheatsEnabled(boolean enabled) {
        cheats.setEnabled(enabled);
    }

    /** Delegates to {@link CheatState#applyToCurrentWorld(boolean)}; false = not allowed. */
    public boolean applyCheatsToCurrentWorld(boolean enabled) {
        return cheats.applyToCurrentWorld(enabled);
    }

    /** Delegates to {@link CheatState#isEnabled()}. */
    public boolean isCheatsEnabled() {
        return cheats.isEnabled();
    }

    /**
     * The session world's PvP rule, mirrored from the server ({@code PvpStateS2C}, sent on join
     * and on every {@code /pvp} change — issue #343). Decides whether another player's figure is a
     * combat target at all; the server still refuses hits while it is off.
     */
    private volatile boolean pvpEnabled;

    public void setPvpEnabled(boolean enabled) {
        this.pvpEnabled = enabled;
    }

    public static boolean isPvpEnabled() {
        Game game = instance;
        return game != null && game.pvpEnabled;
    }
    
    /**
     * Gets the memory leak detector.
     */
    public static MemoryLeakDetector getMemoryLeakDetector() {
        return getInstance().services.memoryLeakDetector();
    }
    
    /** Delegates to {@link com.stonebreak.core.diagnostics.GameDiagnostics#triggerMemoryLeakAnalysis()}. */
    public static void triggerMemoryLeakAnalysis() {
        com.stonebreak.core.diagnostics.GameDiagnostics.triggerMemoryLeakAnalysis();
    }
    
    /**
     * Gets the debug overlay.
     */
    public static DebugOverlay getDebugOverlay() {
        return getInstance().services.debugOverlay();
    }
    
    /** Delegates to {@link com.stonebreak.core.diagnostics.GameDiagnostics#toggleDebugOverlay()}. */
    public static void toggleDebugOverlay() {
        com.stonebreak.core.diagnostics.GameDiagnostics.toggleDebugOverlay();
    }

    /** F1: hides the crosshair, hotbar, chat and world-space HUD while playing (screens and menus still draw). */
    private boolean hudHidden;

    public static void toggleHudHidden() {
        Game game = getInstance();
        game.hudHidden = !game.hudHidden;
    }

    public static boolean isHudHidden() {
        Game game = instance;
        return game != null && game.hudHidden;
    }

    /**
     * Gets the loading screen.
     */
    public LoadingScreen getLoadingScreen() {
        return screens.loadingScreen();
    }

    /**
     * Gets the world select screen.
     */
    public WorldSelectScreen getWorldSelectScreen() {
        return screens.worldSelectScreen();
    }

    /**
     * Gets the character creation screen.
     */
    public CharacterCreationScreen getCharacterCreationScreen() {
        return screens.characterCreationScreen();
    }

    /**
     * Gets the terrain mapper screen (preview + world creation).
     */
    public TerrainMapperScreen getTerrainMapperScreen() {
        return screens.terrainMapperScreen();
    }

    /**
     * Gets the boot-time Sonar Arts intro screen.
     */
    public SonarArtsIntroScreen getStartupIntroScreen() {
        return screens.startupIntroScreen();
    }

    /**
     * Gets the game-launch terrain model setup screen.
     */
    public com.stonebreak.ui.modelSetup.ModelSetupScreen getModelSetupScreen() {
        return screens.modelSetupScreen();
    }

    /**
     * Gets the world save system for manual save operations.
     */
    public SaveService getSaveService() {
        return worldSession.saveService();
    }

    // ---- World-metadata setters / getters ----
    // Used by WorldLifecycle and the client-world bootstrap to mutate fields
    // whose public API (getters above) lives on Game.

    public void setSaveService(SaveService saveService) {
        worldSession.setSaveService(saveService);
    }

    public WorldData getCurrentWorldData() {
        return worldSession.currentWorldData();
    }

    public void setCurrentWorldData(WorldData currentWorldData) {
        worldSession.setCurrentWorldData(currentWorldData);
    }

    public String getCurrentWorldName() {
        return worldSession.currentWorldName();
    }

    public void setCurrentWorldName(String currentWorldName) {
        worldSession.setCurrentWorldName(currentWorldName);
    }

    public long getCurrentWorldSeed() {
        return worldSession.currentWorldSeed();
    }

    public void setCurrentWorldSeed(long currentWorldSeed) {
        worldSession.setCurrentWorldSeed(currentWorldSeed);
    }

    public void setTimeOfDay(TimeOfDay timeOfDay) {
        services.setTimeOfDay(timeOfDay);
    }

    public void setWeather(com.stonebreak.world.weather.ClientWeather weather) {
        services.setWeather(weather);
    }

    // ---- World lifecycle (client render world) ----

    /** Invalidate any in-flight client-world build (called from session shutdown). */
    public void cancelClientWorldBuild() {
        clientWorldBuilder.cancel();
    }

    /**
     * True when inbound network state can be applied to {@code Game.getWorld()} /
     * {@code Game.getEntityManager()}: both exist AND no client-world build is mid-swap.
     */
    public static boolean isClientWorldReady() {
        Game game = instance;
        return game != null && game.clientWorldBuilder.isReady();
    }

    /** The main menu backdrop's render world (showcase or preview) is installed and may be drawn. */
    public static boolean isBackdropWorldReady() {
        Game game = instance;
        return game != null && game.clientWorldBuilder.isBackdropInstalled();
    }

    /**
     * True while a world the player plays is installed: world and player present, and not the main
     * menu's live backdrop world, the showcase or the preview (which occupy the same slots behind the menu). Use this, never a
     * bare {@code getWorld() != null}, to ask "is the player in a game?".
     */
    public static boolean isInGameWorld() {
        return getWorld() != null && getPlayer() != null && !com.stonebreak.network.MultiplayerSession.isMenuBackdrop();
    }

    /**
     * Builds the client render world for a joined session. See
     * {@link com.stonebreak.core.world.ClientWorldBuilder}.
     */
    public void startClientWorld(String worldName, long seed,
                                 com.stonebreak.world.generation.TerrainGeneratorType generatorType,
                                 org.joml.Vector3dc spawn) {
        startClientWorld(worldName, seed, generatorType, null, spawn);
    }

    /** As above for a world of the given terrain scale (null = 1:4). */
    public void startClientWorld(String worldName, long seed,
                                 com.stonebreak.world.generation.TerrainGeneratorType generatorType,
                                 com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset terrainScale,
                                 org.joml.Vector3dc spawn) {
        startClientWorld(worldName, seed, generatorType, terrainScale, null, null, spawn);
    }

    /**
     * As above for a world of the given terrain scale, climate layout and height curve (null = 1:4 / belts / the
     * current curve): a DaedalusTGM-Exp client builds its FastLOD and queries from the server world's own tiles.
     */
    public void startClientWorld(String worldName, long seed,
                                 com.stonebreak.world.generation.TerrainGeneratorType generatorType,
                                 com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset terrainScale,
                                 com.stonebreak.world.generation.ClimateLayout climateLayout,
                                 com.stonebreak.world.generation.HeightCurveVersion heightCurve,
                                 org.joml.Vector3dc spawn) {
        startClientWorld(worldName, seed, generatorType, terrainScale, climateLayout, heightCurve, null, spawn);
    }

    /** As above with the server world's Standard shape (null = the current one). */
    public void startClientWorld(String worldName, long seed,
                                 com.stonebreak.world.generation.TerrainGeneratorType generatorType,
                                 com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset terrainScale,
                                 com.stonebreak.world.generation.ClimateLayout climateLayout,
                                 com.stonebreak.world.generation.HeightCurveVersion heightCurve,
                                 com.stonebreak.world.generation.StandardShapeVersion standardShape,
                                 org.joml.Vector3dc spawn) {
        startClientWorld(worldName, seed, generatorType, terrainScale, climateLayout, heightCurve, standardShape, null,
            spawn);
    }

    /** As above with the server world's feature set (null = the current one; The Shade). */
    public void startClientWorld(String worldName, long seed,
                                 com.stonebreak.world.generation.TerrainGeneratorType generatorType,
                                 com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset terrainScale,
                                 com.stonebreak.world.generation.ClimateLayout climateLayout,
                                 com.stonebreak.world.generation.HeightCurveVersion heightCurve,
                                 com.stonebreak.world.generation.StandardShapeVersion standardShape,
                                 com.stonebreak.world.generation.WorldFeatureVersion worldFeatures,
                                 org.joml.Vector3dc spawn) {
        clientWorldBuilder.start(worldName, seed, generatorType, terrainScale, climateLayout, heightCurve,
            standardShape, worldFeatures, spawn);
    }

    /** {@link #startClientWorld(String, long, com.stonebreak.world.generation.TerrainGeneratorType, org.joml.Vector3dc)}
     *  from a float spawn (handshake packets that still carry floats). */
    public void startClientWorld(String worldName, long seed,
                                 com.stonebreak.world.generation.TerrainGeneratorType generatorType,
                                 org.joml.Vector3f spawn) {
        startClientWorld(worldName, seed, generatorType, new org.joml.Vector3d(spawn));
    }
}
