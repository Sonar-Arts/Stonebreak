package com.stonebreak.core.screens;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.stonebreak.core.Game;
import com.stonebreak.crafting.CraftingManager;
import com.stonebreak.crafting.SmeltingManager;
import com.stonebreak.input.InputHandler;
import com.stonebreak.player.Player;
import com.stonebreak.rendering.Renderer;
import com.stonebreak.ui.DeathMenu;
import com.stonebreak.ui.LoadingScreen;
import com.stonebreak.ui.MainMenu;
import com.stonebreak.ui.PauseMenu;
import com.stonebreak.ui.characterCreation.CharacterCreationScreen;
import com.stonebreak.ui.characterScreen.CharacterScreen;
import com.stonebreak.ui.furnace.FurnaceScreen;
import com.stonebreak.ui.glossaryScreen.GlossaryScreen;
import com.stonebreak.ui.inventoryScreen.InventoryScreen;
import com.stonebreak.ui.multiplayerMenu.HostWorldScreen;
import com.stonebreak.ui.multiplayerMenu.JoinWorldScreen;
import com.stonebreak.ui.recipeScreen.RecipeScreen;
import com.stonebreak.ui.saveChanges.SaveChangesDialog;
import com.stonebreak.ui.settingsMenu.SettingsMenu;
import com.stonebreak.ui.startupIntro.SonarArtsIntroScreen;
import com.stonebreak.ui.statisticsScreen.StatisticsScreen;
import com.stonebreak.ui.terrainMapper.TerrainMapperScreen;
import com.stonebreak.ui.workbench.WorkbenchScreen;
import com.stonebreak.ui.worldSelect.WorldSelectScreen;

/**
 * Every screen the game can show, and the two points at which they come into existence.
 *
 * <p>Screens split cleanly by what they depend on. The <em>shell</em> screens — menus, the loading
 * screen, the intro — need only the renderer, so they exist for the whole run. The <em>in-world</em>
 * screens (inventory, character sheet, workbench, furnace, recipe book) need a live player and are
 * rebuilt whenever a world is entered.</p>
 */
public final class GameScreens {

    private static final Logger logger = LoggerFactory.getLogger(GameScreens.class);

    // Shell screens — created once from the renderer.
    private PauseMenu pauseMenu;
    private DeathMenu deathMenu;
    private StatisticsScreen statisticsScreen;
    private GlossaryScreen glossaryScreen;
    private SaveChangesDialog saveChangesDialog;
    private MainMenu mainMenu;
    private SettingsMenu settingsMenu;
    private com.stonebreak.ui.settingsMenu.SettingsOverlay settingsOverlay;
    private HostWorldScreen hostWorldScreen;
    private JoinWorldScreen joinWorldScreen;
    private LoadingScreen loadingScreen;
    private WorldSelectScreen worldSelectScreen;
    private CharacterCreationScreen characterCreationScreen;
    private TerrainMapperScreen terrainMapperScreen;
    private SonarArtsIntroScreen startupIntroScreen;
    private com.stonebreak.ui.modelSetup.ModelSetupScreen modelSetupScreen;
    private com.stonebreak.ui.focusBattle.FocusBattleScreen focusBattleScreen;

    // In-world screens — rebuilt per world, so they stay null outside one.
    private InventoryScreen inventoryScreen;
    private CharacterScreen characterScreen;
    private WorkbenchScreen workbenchScreen;
    private FurnaceScreen furnaceScreen;
    private com.stonebreak.ui.chest.ChestScreen chestScreen;
    private com.stonebreak.ui.runes.RuneScreen runeScreen;
    private RecipeScreen recipeScreen;

    /**
     * Builds the screens that exist for the whole run.
     *
     * <p>Call this only once the sound system is initialized: {@link SonarArtsIntroScreen} loads its
     * soundtrack (and opens its film) from its constructor, and a sample loaded before the audio engine
     * starts is skipped, leaving the intro silent.</p>
     */
    public void createShellScreens(Renderer renderer) {
        var skija = renderer.getSkijaBackend();

        pauseMenu = new PauseMenu();
        // The shipped OMUI/SBUI pause screen (#297).
        pauseMenu.setPresentation(new com.stonebreak.ui.pauseMenu.PauseDocument(
                com.stonebreak.ui.runtime.screens.DocumentScreenHost.get()));
        statisticsScreen = new StatisticsScreen();
        statisticsScreen.setPresentation(new com.stonebreak.ui.runtime.screens.PresentedDocument(
                StatisticsScreen.DOCUMENT_ID, com.stonebreak.ui.runtime.screens.DocumentScreenHost.get(),
                com.stonebreak.ui.runtime.screens.DocumentScreen.Options.screen()));
        glossaryScreen = new GlossaryScreen();
        glossaryScreen.setPresentation(new com.stonebreak.ui.runtime.screens.PresentedDocument(
                GlossaryScreen.DOCUMENT_ID, com.stonebreak.ui.runtime.screens.DocumentScreenHost.get(),
                com.stonebreak.ui.runtime.screens.DocumentScreen.Options.screen()));
        saveChangesDialog = new SaveChangesDialog();
        saveChangesDialog.setPresentation(new com.stonebreak.ui.runtime.screens.PresentedDocument(
                SaveChangesDialog.DOCUMENT_ID, com.stonebreak.ui.runtime.screens.DocumentScreenHost.get(),
                com.stonebreak.ui.runtime.screens.DocumentScreen.Options.screen()));
        deathMenu = new DeathMenu();
        // The shipped OMUI/SBUI death screen (#299).
        deathMenu.setPresentation(new com.stonebreak.ui.runtime.screens.PresentedDocument(DeathMenu.DOCUMENT_ID,
                com.stonebreak.ui.runtime.screens.DocumentScreenHost.get(),
                com.stonebreak.ui.runtime.screens.DocumentScreen.Options.screen()));
        mainMenu = new MainMenu();
        com.stonebreak.ui.runtime.screens.StateScreens.get().register(com.stonebreak.core.GameState.MAIN_MENU,
                new com.stonebreak.ui.mainMenu.MainMenuDocument(mainMenu,
                        com.stonebreak.ui.runtime.screens.DocumentScreenHost.get()));
        settingsMenu = new SettingsMenu();
        // The settings sheet: an overlay over the main menu or the pause menu, never a state of its own.
        settingsOverlay = new com.stonebreak.ui.settingsMenu.SettingsOverlay(settingsMenu);
        settingsOverlay.setPresentation(new com.stonebreak.ui.runtime.screens.PresentedDocument(
                com.stonebreak.ui.settingsMenu.SettingsOverlay.DOCUMENT_ID,
                com.stonebreak.ui.runtime.screens.DocumentScreenHost.get(),
                com.stonebreak.ui.runtime.screens.DocumentScreen.Options.menu()));
        settingsOverlay.setOnOpened(() -> {
            com.stonebreak.ui.DebugOverlay debug = com.stonebreak.core.Game.getDebugOverlay();
            if (debug != null) {
                debug.hide(); // F3 never draws over the settings sheet
            }
        });
        hostWorldScreen = new HostWorldScreen();
        joinWorldScreen = new JoinWorldScreen();
        // Screens that are a game state: their shipped documents follow the state (#299).
        stateDocument(com.stonebreak.core.GameState.MULTIPLAYER_MENU, "multiplayer");
        stateDocument(com.stonebreak.core.GameState.HOST_WORLD_SELECT, "host_world");
        stateDocument(com.stonebreak.core.GameState.JOIN_WORLD_SCREEN, "join_world");
        loadingScreen = new LoadingScreen();
        loadingScreen.setPresentation(new com.stonebreak.ui.runtime.screens.PresentedDocument(
                LoadingScreen.DOCUMENT_ID, com.stonebreak.ui.runtime.screens.DocumentScreenHost.get(),
                com.stonebreak.ui.runtime.screens.DocumentScreen.Options.menu()));
        worldSelectScreen = new WorldSelectScreen();
        // A Daedalus world selected in the list: start its terrain model now, so entering the world does not wait for
        // the service's 7.5-11 s start (FX2); any other selection, or leaving the list, stops an unclaimed prestart.
        worldSelectScreen.setSelectionWatcher(w -> {
            var pipe = com.stonebreak.world.generation.diffusion.tgmpipe.TGMPipe.getInstance();
            if (w != null && w.getGeneratorType() == com.stonebreak.world.generation.TerrainGeneratorType.DIFFUSION) {
                pipe.prestart(w.getTerrainModel());
            } else {
                pipe.releasePrestart();
            }
        });
        stateDocument(com.stonebreak.core.GameState.WORLD_SELECT, "world_select");
        characterCreationScreen = new CharacterCreationScreen(skija);
        stateDocument(com.stonebreak.core.GameState.CHARACTER_CREATION, CharacterCreationScreen.DOCUMENT_ID); // #301
        modelSetupScreen = new com.stonebreak.ui.modelSetup.ModelSetupScreen();
        // The terrain model's launch setup (Daedalus): its shipped document follows MODEL_SETUP.
        stateDocument(com.stonebreak.core.GameState.MODEL_SETUP, com.stonebreak.ui.modelSetup.ModelSetupScreen.DOCUMENT_ID);
        terrainMapperScreen = new TerrainMapperScreen();
        // The shipped terrain mapper (#301): the screen keeps the keyboard (MenuInputRouter routes it).
        stateDocument(com.stonebreak.core.GameState.TERRAIN_MAPPER, TerrainMapperScreen.DOCUMENT_ID);
        startupIntroScreen = new SonarArtsIntroScreen();
        // The shipped intro document (#301); the game starts in STARTUP_INTRO, so show it now.
        com.stonebreak.ui.runtime.screens.StateScreens.get().register(com.stonebreak.core.GameState.STARTUP_INTRO,
                new com.stonebreak.ui.startupIntro.IntroDocument(startupIntroScreen,
                        com.stonebreak.ui.runtime.screens.DocumentScreenHost.get()));
        if (com.stonebreak.core.Game.getInstance().getState() == com.stonebreak.core.GameState.STARTUP_INTRO) {
            com.stonebreak.ui.runtime.screens.StateScreens.get().stateChanged(com.stonebreak.core.GameState.STARTUP_INTRO);
        }
        // Needs only the backend; the battle coordinator binds/unbinds it per encounter.
        focusBattleScreen = new com.stonebreak.ui.focusBattle.FocusBattleScreen(skija);
        // The shipped battle HUD document (#301), shown while the screen is bound.
        focusBattleScreen.setPresentation(new com.stonebreak.ui.focusBattle.BattleHudDocument(focusBattleScreen,
                com.stonebreak.ui.runtime.screens.DocumentScreenHost.get()));
    }

    /** Shows the shipped document {@code screens/<id>.omui} whenever the game is in {@code state}. */
    private static void stateDocument(com.stonebreak.core.GameState state, String id) {
        com.stonebreak.ui.runtime.screens.StateScreens.get().register(state,
                new com.stonebreak.ui.runtime.screens.PresentedDocument(id,
                        com.stonebreak.ui.runtime.screens.DocumentScreenHost.get(),
                        com.stonebreak.ui.runtime.screens.DocumentScreen.Options.menu()));
    }

    /**
     * Builds the screens that need a live player. The recipe book is skipped with a warning when
     * there is no crafting manager rather than failing the whole world load.
     */
    public void createWorldScreens(Game game, Player player, Renderer renderer, InputHandler inputHandler,
                                   CraftingManager craftingManager, SmeltingManager smeltingManager) {
        inventoryScreen = new InventoryScreen(player.getInventory(), inputHandler, craftingManager);
        // The inventory needs the back-reference to drive tooltips and hover state.
        player.getInventory().setInventoryScreen(inventoryScreen);
        // The shipped inventory screen (#300).
        inventoryScreen.setPresentation(new com.stonebreak.ui.runtime.screens.ContainerDocument(
                InventoryScreen.DOCUMENT_ID, com.stonebreak.ui.runtime.screens.DocumentScreenHost.get()));
        // ... and the gameplay HUD around the hotbar (informational: it never takes input).
        inventoryScreen.setHudPresentation(new com.stonebreak.ui.runtime.screens.PresentedDocument(
                InventoryScreen.HUD_DOCUMENT_ID, com.stonebreak.ui.runtime.screens.DocumentScreenHost.get(),
                com.stonebreak.ui.runtime.screens.DocumentScreen.Options.hud()));
        inventoryScreen.syncPresentation(game.getState());

        characterScreen = new CharacterScreen(player, renderer);
        // The shipped character sheet (#301), shown while the sheet is open.
        characterScreen.setPresentation(new com.stonebreak.ui.runtime.screens.PresentedDocument(
                CharacterScreen.DOCUMENT_ID, com.stonebreak.ui.runtime.screens.DocumentScreenHost.get(),
                com.stonebreak.ui.runtime.screens.DocumentScreen.Options.screen()));
        characterScreen.syncPresentation(game.getState());

        workbenchScreen = new WorkbenchScreen(game, player.getInventory(), inputHandler, craftingManager);
        furnaceScreen = new FurnaceScreen(game, player.getInventory(), inputHandler, smeltingManager);
        // The shipped OMUI/SBUI furnace screen (#298).
        furnaceScreen.setPresentation(new com.stonebreak.ui.furnace.FurnaceDocument(
                com.stonebreak.ui.runtime.screens.DocumentScreenHost.get()));
        chestScreen = new com.stonebreak.ui.chest.ChestScreen(game, player.getInventory(), inputHandler);
        chestScreen.setPresentation(new com.stonebreak.ui.chest.ChestDocument(
                com.stonebreak.ui.runtime.screens.DocumentScreenHost.get()));
        runeScreen = new com.stonebreak.ui.runes.RuneScreen(new com.stonebreak.ui.runes.RuneScreenController(
                new com.stonebreak.ui.runes.RuneScreenController.Context(
                        player.getRunePouch(),
                        player.getManaController(),
                        () -> com.stonebreak.player.combat.magic.runes.RestParams.forCharacter(player.getCharacterStats()),
                        () -> {
                            var time = Game.getTimeOfDay();
                            return time == null ? 0L : time.getDay();
                        },
                        () -> com.stonebreak.ui.runes.RuneCraftSpots.near(Game.getWorld(), player.getPosition(),
                                com.stonebreak.player.PlayerConstants.RUNE_CRAFT_SPOT_RADIUS))));
        runeScreen.setPresentation(new com.stonebreak.ui.runes.RuneDocument(
                com.stonebreak.ui.runtime.screens.DocumentScreenHost.get()));
        // Waking from a slept-through night is an Arcanist's rest.
        player.setOnSleptThroughNight(() -> game.openRuneScreen(com.stonebreak.ui.runes.RuneScreenController.Source.BED));
        // The shipped workbench screen (#300), same rules.
        workbenchScreen.setPresentation(new com.stonebreak.ui.runtime.screens.ContainerDocument(
                WorkbenchScreen.DOCUMENT_ID, com.stonebreak.ui.runtime.screens.DocumentScreenHost.get()));

        if (craftingManager != null) {
            recipeScreen = new RecipeScreen(inputHandler);
            // The shipped recipe book document (#301), same rules as the container screens.
            recipeScreen.setPresentation(new com.stonebreak.ui.runtime.screens.ContainerDocument(
                    RecipeScreen.DOCUMENT_ID, com.stonebreak.ui.runtime.screens.DocumentScreenHost.get()));
        } else {
            logger.error("Skipping RecipeScreen: crafting manager is missing");
        }
    }

    public PauseMenu pauseMenu() {
        return pauseMenu;
    }

    public SaveChangesDialog saveChangesDialog() {
        return saveChangesDialog;
    }

    public DeathMenu deathMenu() {
        return deathMenu;
    }

    public StatisticsScreen statisticsScreen() {
        return statisticsScreen;
    }

    public GlossaryScreen glossaryScreen() {
        return glossaryScreen;
    }

    public MainMenu mainMenu() {
        return mainMenu;
    }

    public SettingsMenu settingsMenu() {
        return settingsMenu;
    }

    public com.stonebreak.ui.settingsMenu.SettingsOverlay settingsOverlay() {
        return settingsOverlay;
    }

    public HostWorldScreen hostWorldScreen() {
        return hostWorldScreen;
    }

    public JoinWorldScreen joinWorldScreen() {
        return joinWorldScreen;
    }

    public LoadingScreen loadingScreen() {
        return loadingScreen;
    }

    public WorldSelectScreen worldSelectScreen() {
        return worldSelectScreen;
    }

    public CharacterCreationScreen characterCreationScreen() {
        return characterCreationScreen;
    }

    public TerrainMapperScreen terrainMapperScreen() {
        return terrainMapperScreen;
    }

    public SonarArtsIntroScreen startupIntroScreen() {
        return startupIntroScreen;
    }

    public com.stonebreak.ui.modelSetup.ModelSetupScreen modelSetupScreen() {
        return modelSetupScreen;
    }

    public com.stonebreak.ui.focusBattle.FocusBattleScreen focusBattleScreen() {
        return focusBattleScreen;
    }

    public InventoryScreen inventoryScreen() {
        return inventoryScreen;
    }

    public CharacterScreen characterScreen() {
        return characterScreen;
    }

    public WorkbenchScreen workbenchScreen() {
        return workbenchScreen;
    }

    public FurnaceScreen furnaceScreen() {
        return furnaceScreen;
    }

    public com.stonebreak.ui.chest.ChestScreen chestScreen() {
        return chestScreen;
    }

    public com.stonebreak.ui.runes.RuneScreen runeScreen() {
        return runeScreen;
    }

    public RecipeScreen recipeScreen() {
        return recipeScreen;
    }
}
