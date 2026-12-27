package com.stonebreak.core.bootstrap;

import com.openmason.engine.audio.SoundSystem;
import com.stonebreak.config.Settings;
import com.stonebreak.player.Player;
import com.stonebreak.mobs.sbe.SbeEntityRegistry;
import com.stonebreak.rendering.Renderer;
import com.stonebreak.ui.DebugOverlay;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;
import com.stonebreak.world.save.SaveService;
import com.stonebreak.world.save.model.WorldData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Holds the side-effect / configuration steps that {@code Game}'s init
 * methods used to inline (sound loading, engine pre-init, diagnostics
 * startup, MMS guard rails). Field wiring stays on {@code Game} — this
 * class provides reusable building blocks, not an alternate assembler.
 */
public final class GameBootstrap {

    private static final Logger logger = LoggerFactory.getLogger(GameBootstrap.class);

    private GameBootstrap() {
    }

    /**
     * Starts the native audio engine, loads the global (non-asset) sound samples, and
     * applies the saved master-volume setting. Block/entity sounds are NOT
     * loaded here — they are declared per asset in SBO/SBE {@code sounds[]}
     * sections and resolved lazily on first playback (see
     * {@code com.stonebreak.audio.BlockSounds}/{@code EntitySounds}).
     */
    public static void configureSoundSystem(SoundSystem soundSystem) {
        soundSystem.initialize();
        com.stonebreak.audio.GameSoundLoader.load(soundSystem, "blockpickup", "/sounds/BlockPickup.wav");
        com.stonebreak.audio.GameSoundLoader.load(soundSystem, "stonebreak:craft_success", "/sounds/CraftSuccess.wav");
        com.stonebreak.audio.GameSoundLoader.load(soundSystem, "stonebreak:craft_failure", "/sounds/CraftFailure.wav");
        com.stonebreak.audio.WeatherAudio.load(soundSystem);

        soundSystem.setMasterVolume(Settings.getInstance().getMasterVolume());
    }

    /**
     * Creates the F3 debug overlay, logging its readiness.
     */
    public static DebugOverlay createDebugOverlay() {
        DebugOverlay overlay = new DebugOverlay();
        logger.debug("Debug overlay initialized (F3 to toggle).");
        return overlay;
    }

    /**
     * Discovers and decodes every SBE entity asset under {@code sbe/Mobs/} so
     * the cost is paid up front rather than on the first entity spawn.
     */
    public static void initializeEntityAssets() {
        int count = SbeEntityRegistry.scanAndLoad();
        logger.debug("SBE entity registry loaded {} entit(ies)", count);
        // Shipped FX (Stonebreak#435): decoded up front like the SBEs, so the first break pays nothing.
        com.stonebreak.fx.sbfx.ShippedFx.scanAndLoad();
    }

    /** Hands the renderer's baked block stamps to the native world configuration, before any world exists. */
    public static void configureEngine(Renderer renderer) {
        if (renderer != null) {
            renderer.applySBODispatcher();
        }
    }

    /**
     * Re-points an existing {@link SaveService} at fresh world/player
     * instances during world-component re-init.
     */
    public static void reinitializeSaveService(SaveService saveService, WorldData worldData, Player player, World world) {
        if (saveService == null || worldData == null) {
            return;
        }
        logger.debug("[SAVE-SYSTEM] Updating save service references during world component initialization");
        saveService.initialize(worldData, player, world);
    }
}
