package com.stonebreak.core.world;

import com.stonebreak.core.Game;
import com.stonebreak.player.Player;
import com.stonebreak.ui.DebugOverlay;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;

/**
 * Handles world replacement and reset flows for the two-world model. Builds the client RENDER
 * world ({@link #createClientWorldInstance}) and swaps it in ({@link #replaceWorldInstance});
 * the authoritative world is owned by the server ({@code ServerLevel}), not here.
 */
public final class WorldLifecycle {

    private final Game game;

    public WorldLifecycle(Game game) {
        this.game = game;
    }

    /**
     * The one way out of a world to the main menu (issue #368): Pause → Quit to menu, a host
     * quit, kick or timeout, a failed client-world build and leaving character creation all
     * come here. Resets the world first (crafting grids back to the player while the session
     * can still ship them, client world + GPU meshes + shadow entities freed, FastLOD store
     * closed, world name cleared), then ends the session and shows the menu.
     */
    public void leaveToMenu() {
        game.cancelClientWorldBuild(); // a build still in flight must not install a world after the reset
        resetWorld();
        com.stonebreak.network.MultiplayerSession.shutdown();
        // The worlds have closed their terrain: the Daedalus pipeline (models, GPU memory, pinned host caches) goes
        // too instead of idling under the menu (2026-11-20). A no-op when it is not running; the world list's
        // prestart or the next world starts it again (~1 s).
        com.stonebreak.world.generation.diffusion.tgmpipe.TGMPipe.getInstance().shutdown();
        game.setState(com.stonebreak.core.GameState.MAIN_MENU);
        if (game.getPauseMenu() != null) {
            game.getPauseMenu().setVisible(false);
        }
    }

    /**
     * Resets the world state without fully cleaning up resources. Used when
     * returning to main menu from gameplay.
     */
    @SuppressWarnings("deprecation")
    public void resetWorld() {
        com.stonebreak.battletest.BattleTestSession.leave();
        System.out.println("========================================");
        System.out.println("[MAIN-MENU-TRANSITION] Starting complete world reset...");
        System.out.println("========================================");

        // A UI drag in flight must end (returning its payload to its source) before anything
        // below snapshots the inventory (#288).
        com.stonebreak.ui.runtime.GameUiInput.get().cancelAll(
                com.openmason.engine.ui.runtime.input.CancelReason.DISCONNECT);

        // Before the save flush captures the inventory: anything still on the cursor or in
        // a crafting grid lives only in these per-world screens and would be lost (issue #307).
        returnCraftingGridsToPlayer(game);

        if (game.getSaveService() != null) {
            System.out.println("[WORLD-ISOLATION] Flushing saves before world reset");
            game.getSaveService().flushSavesBlocking("world reset");
        } else {
            System.out.println("[WORLD-ISOLATION] No save system present during world reset");
        }

        if (game.getSaveService() != null) {
            try {
                game.getSaveService().stopAutoSave();
                System.out.println("[WORLD-ISOLATION] Stopped auto-save system for clean reset");
            } catch (Exception e) {
                System.err.println("[WORLD-ISOLATION] Error stopping auto-save: " + e.getMessage());
            }
        }

        System.out.println("[WORLD-ISOLATION] Player data preserved for world switching");

        World world = Game.getWorld();
        if (world != null) {
            try {
                world.clearWorldData();
                System.out.println("[WORLD-ISOLATION] World chunks and caches cleared");
            } catch (Exception e) {
                System.err.println("[WORLD-ISOLATION] Error clearing world data: " + e.getMessage());
            }
        } else {
            System.out.println("[WORLD-ISOLATION] No world to clear");
        }

        com.stonebreak.mobs.entities.EntityManager entityManager = Game.getEntityManager();
        if (entityManager != null) {
            try {
                entityManager.cleanup();
                System.out.println("[BACKGROUND-SYSTEMS] ✓ Stopped EntityManager - no more cows or entities running");
            } catch (Exception e) {
                System.err.println("[BACKGROUND-SYSTEMS] ✗ Error stopping EntityManager: " + e.getMessage());
            }
        } else {
            System.out.println("[BACKGROUND-SYSTEMS] ⚠ No EntityManager to stop (unexpected)");
        }

        game.setCurrentWorldName(null);
        game.setCurrentWorldSeed(0);
        game.setCurrentWorldData(null);
        game.setSaveService(null);
        System.out.println("[WORLD-ISOLATION] ✓ Cleared game metadata and save system for world switching");

        com.stonebreak.ui.debug.GoblinWatchView.clear(); // the goblin watch belongs to the world left
        DebugOverlay debugOverlay = Game.getDebugOverlay();
        if (debugOverlay != null) {
            debugOverlay.hide();
            System.out.println("[MAIN-MENU-TRANSITION] ✓ Hidden debug overlay (F3 menu)");
        }

        System.out.println("========================================");
        System.out.println("[MAIN-MENU-TRANSITION] ✓ World reset completed - main menu is now clean!");
        System.out.println("[MAIN-MENU-TRANSITION] No background systems should be running.");
        System.out.println("========================================");
    }

    /**
     * Returns the inventory's 2x2 grid and every open screen's cursor stack to the player before
     * the save captures the inventory. Crafting tables and furnaces are not emptied: their slots are
     * block state saved with the chunk (issue #307); closing an open one puts its cursor stack back
     * and ships its slots, as Escape does (quitting from WORKBENCH_UI used to lose the stack, #300).
     * Also called by {@code GameShutdown}.
     */
    public static void returnCraftingGridsToPlayer(Game game) {
        try {
            if (game.getWorkbenchScreen() != null && game.getWorkbenchScreen().isVisible()) {
                cursorToInventory(game.getWorkbenchScreen().getSlotInput(), game);
                game.getWorkbenchScreen().close();
            }
            if (game.getFurnaceScreen() != null && game.getFurnaceScreen().isVisible()) {
                cursorToInventory(game.getFurnaceScreen().getController().getInputManager(), game);
                game.getFurnaceScreen().close();
            }
            if (game.getChestScreen() != null && game.getChestScreen().isVisible()) {
                cursorToInventory(game.getChestScreen().getController().getInputManager(), game);
                game.getChestScreen().close();
            }
            if (game.getRuneScreen() != null && game.getRuneScreen().isVisible()) {
                game.getRuneScreen().close(); // nothing to hand back: a carried rune never left the pouch
            }
            if (game.getInventoryScreen() != null) game.getInventoryScreen().returnHeldItemsToPlayer();
        } catch (RuntimeException e) {
            System.err.println("[WORLD-ISOLATION] Error returning crafting grids: " + e.getMessage());
        }
    }

    /**
     * The open screen's cursor stack straight into the player's inventory, which the save that follows
     * captures: closing would put it back into the table or furnace slot, and that slot reaches the
     * server's save only by an asynchronous packet. What does not fit stays for {@code close()} (its slot,
     * else the world).
     */
    private static void cursorToInventory(com.stonebreak.ui.inventoryScreen.handlers.ContainerSlotInput screen, Game game) {
        var player = Game.getPlayer();
        var drag = screen == null ? null : screen.getDragState();
        if (player == null || drag == null || !drag.isDragging()) {
            return;
        }
        com.stonebreak.items.ItemStack held = drag.draggedItemStack;
        held.setCount(held.getCount() - player.getInventory().addItemAndReturnCount(held));
        if (held.isEmpty()) {
            drag.clear();
        }
    }

    /**
     * Creates a client RENDER world (two-world model): fully rendered, but with terrain
     * generation disabled and no save service. Its contents stream in from the authoritative
     * server. MmsAPI must already be initialized.
     */
    public World createClientWorldInstance(long seed,
                                           com.stonebreak.world.generation.TerrainGeneratorType generatorType) {
        return createClientWorldInstance(seed, generatorType, null);
    }

    /** As above for the server world's terrain scale (null = 1:4): the client's generator serves FastLOD. */
    public World createClientWorldInstance(long seed,
                                           com.stonebreak.world.generation.TerrainGeneratorType generatorType,
                                           com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset terrainScale) {
        return createClientWorldInstance(seed, generatorType, terrainScale, null, null);
    }

    /**
     * As above with the server world's climate layout and height curve (null = belts / the current curve):
     * DIFFUSION worlds build their terrain from them.
     */
    public World createClientWorldInstance(long seed,
                                           com.stonebreak.world.generation.TerrainGeneratorType generatorType,
                                           com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset terrainScale,
                                           com.stonebreak.world.generation.ClimateLayout climateLayout,
                                           com.stonebreak.world.generation.HeightCurveVersion heightCurve) {
        return createClientWorldInstance(seed, generatorType, terrainScale, climateLayout, heightCurve, null);
    }

    /** As above with the server world's Standard shape (null = the current one). */
    public World createClientWorldInstance(long seed,
                                           com.stonebreak.world.generation.TerrainGeneratorType generatorType,
                                           com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset terrainScale,
                                           com.stonebreak.world.generation.ClimateLayout climateLayout,
                                           com.stonebreak.world.generation.HeightCurveVersion heightCurve,
                                           com.stonebreak.world.generation.StandardShapeVersion standardShape) {
        return createClientWorldInstance(seed, generatorType, terrainScale, climateLayout, heightCurve, standardShape,
            null);
    }

    /** As above with the server world's feature set (null = the current one; The Shade). */
    public World createClientWorldInstance(long seed,
                                           com.stonebreak.world.generation.TerrainGeneratorType generatorType,
                                           com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset terrainScale,
                                           com.stonebreak.world.generation.ClimateLayout climateLayout,
                                           com.stonebreak.world.generation.HeightCurveVersion heightCurve,
                                           com.stonebreak.world.generation.StandardShapeVersion standardShape,
                                           com.stonebreak.world.generation.WorldFeatureVersion worldFeatures) {
        World w = World.createClientView(new WorldConfiguration(), seed, generatorType, terrainScale, climateLayout,
            heightCurve, standardShape, worldFeatures);
        // Singleplayer / host / the menu showcase: borrow the integrated server's terrain (same identity) instead of a
        // second generator with its own tile caches. A remote client finds no server and builds its own.
        w.setTerrainSource(WorldLifecycle::integratedServerWorld);
        return w;
    }

    /** The integrated server's world in this process, or null (a remote client, or no session). */
    static World integratedServerWorld() {
        var server = com.stonebreak.network.MultiplayerSession.getServer();
        var ctx = server != null ? server.worldContext() : null;
        var level = ctx != null ? ctx.serverLevel() : null;
        return level != null ? level.world() : null;
    }

    /**
     * Replaces the current world with a new instance, disposes of the old
     * one, creates a fresh player, and re-runs world-dependent bootstrap.
     *
     * <p>Called from the {@code ClientWorld-Build} thread while the main thread keeps ticking and drawing
     * {@code Game.getWorld()}. The new world is published FIRST and the old one is closed on the MAIN thread
     * (between frames): closing it here used to free its native {@code CubeWorld} under the main thread's
     * per-tick queries ({@code WeatherAudio} -> {@code World.topY}: "CubeWorld is closed", or a native call
     * racing the free).
     */
    public void replaceWorldInstance(World newWorld) {
        World oldWorld = Game.getWorld();

        Player newPlayer = new Player(newWorld);
        com.stonebreak.player.PlayerLooks.applyTo(newPlayer.mounts());
        System.out.println("[WORLD-ISOLATION] Created fresh player for new world to ensure inventory isolation");

        if (newWorld != null) {
            game.initWorldComponents(newWorld, newPlayer);
            System.out.println("[WORLD-ISOLATION] Initialized world components for new world");
        }

        if (oldWorld != null && oldWorld != newWorld) {
            game.runOnMainThread(() -> {
                try {
                    oldWorld.cleanup();
                } catch (RuntimeException e) {
                    System.err.println("[WORLD-ISOLATION] Error cleaning up the replaced world: " + e);
                }
            });
        }

        System.out.println("[WORLD-ISOLATION] World instance replaced successfully");
    }
}
