package com.stonebreak.ui.settingsMenu.handlers;

import com.stonebreak.config.Settings;
import com.stonebreak.ui.settingsMenu.config.CategoryState;
import com.stonebreak.ui.settingsMenu.managers.SettingsEffects;
import com.stonebreak.ui.settingsMenu.managers.SettingsManager;
import com.stonebreak.ui.settingsMenu.managers.StateManager;

/**
 * Handles action execution and navigation for the settings menu.
 * Manages button callbacks, settings application, and navigation.
 */
public class ActionHandler {
    
    private final StateManager stateManager;
    private final SettingsManager settingsManager;
    private final Settings settings;
    
    public ActionHandler(StateManager stateManager, SettingsManager settingsManager, Settings settings) {
        this.stateManager = stateManager;
        this.settingsManager = settingsManager;
        this.settings = settings;
    }
    
    /**
     * Executes the action associated with the currently selected setting.
     */
    public void executeSelectedAction() {
        // Get the current setting type based on category and selection
        CategoryState.SettingType[] settings = stateManager.getSelectedCategory().getSettings();
        CategoryState.SettingType currentSetting;
        
        if (stateManager.getSelectedSettingInCategory() < settings.length) {
            currentSetting = settings[stateManager.getSelectedSettingInCategory()];
        } else {
            // Handle Apply/Back buttons
            int buttonIndex = stateManager.getSelectedSettingInCategory() - settings.length;
            currentSetting = (buttonIndex == 0) ? CategoryState.SettingType.APPLY : CategoryState.SettingType.BACK;
        }
        
        if (currentSetting == null) return;
        
        switch (currentSetting) {
            case RESOLUTION -> stateManager.getResolutionButton().toggle();
            case VOLUME -> {} // Volume handled by mouse/keyboard interaction
            case MUSIC_VOLUME -> {} // Music volume handled by mouse/keyboard interaction
            case MUSIC_ENABLED -> toggleMusic();
            case CROSSHAIR_STYLE -> stateManager.getCrosshairStyleButton().toggle();
            case CROSSHAIR_SIZE -> {} // Crosshair size handled by mouse/keyboard interaction
            case PLAYER_NAME_TAGS -> togglePlayerNameTags();
            case PAUSE_WORLD -> togglePauseWorld();
            case HIDE_ARM_WITH_HUD -> toggleHideArmWithHud();
            case LIVE_MENU_BACKGROUND -> toggleLiveMenuBackground();
            case LEAF_TRANSPARENCY -> toggleLeafTransparency();
            case COSMETIC_SHAPES -> toggleCosmeticShapes();
            case WATER_SHADER -> toggleWaterShader();
            case CLOUD_QUALITY -> stateManager.getCloudsButton().toggle();
            case GOD_RAYS -> toggleGodRays();
            case BLOOM -> toggleBloom();
            case AMBIENT_OCCLUSION -> toggleAmbientOcclusion();
            case ANTI_ALIASING -> stateManager.getAntiAliasingButton().toggle();
            case TONE_MAPPING -> stateManager.getToneMappingButton().toggle();
            case SHADOWS -> toggleShadows();
            case SHADOW_QUALITY -> stateManager.getShadowQualityButton().toggle();
            case SHADOW_DISTANCE -> {} // Shadow distance handled by mouse/keyboard interaction
            case MAX_LIGHT_SOURCES -> {} // Max light sources handled by mouse/keyboard interaction
            case SMOOTH_LIGHTING -> toggleSmoothLighting();
            case PARTICLES -> toggleParticles();
            case PARTICLE_DENSITY -> {} // Particle density handled by mouse/keyboard interaction
            case LOD_ENABLED -> toggleLodEnabled();
            case LOD_QUALITY -> stateManager.getLodQualityButton().toggle();
            case VSYNC -> toggleVsync();
            case MAX_FPS -> {} // Max FPS handled by mouse/keyboard interaction
            case APPLY -> applySettings();
            case BACK -> goBack();
            default -> {}
        }
    }
    
    /**
     * Applies all current settings and saves them to persistent storage.
     * Does not exit the settings menu, allowing users to continue making adjustments.
     */
    public void applySettings() {
        // Persist + apply everything except a pending UI-scale change. At this point
        // settings.getUiScale() is still the previous value, so this save records the
        // old scale; the new scale is only persisted once the user confirms it below.
        settings.saveSettings();

        settingsManager.applyAudioSettings();
        settingsManager.applyCrosshairSettings();
        settingsManager.applyDisplaySettings();
        settingsManager.applyWorldDistanceSettings();

        maybeBeginUiScaleConfirmation();

        System.out.println("Settings applied successfully!");
        // Note: Removed goBack() call - users should be able to continue adjusting settings
    }

    /**
     * If the UI-scale slider differs from the live scale, apply it immediately and
     * open the keep/revert confirmation. The new scale is NOT saved until kept, so a
     * timeout or revert restores the previous value without touching disk.
     */
    private void maybeBeginUiScaleConfirmation() {
        float pending = stateManager.getUiScaleSlider().value();
        float current = settings.getUiScale();
        if (Math.abs(pending - current) < 0.001f) return;

        stateManager.startUiScaleConfirmation(current);
        settings.setUiScale(pending);
        stateManager.resizeWidgets();
    }

    /** "Keep" button: accept the applied scale and persist it. */
    public void confirmUiScale() {
        stateManager.endUiScaleConfirmation();
        settings.saveSettings();
        System.out.println("UI scale kept at " + settings.getUiScale() + "x");
    }

    /** "Revert" button or countdown timeout: restore the previous scale. */
    public void revertUiScale() {
        float previous = stateManager.getUiScalePreviousScale();
        settings.setUiScale(previous);
        stateManager.getUiScaleSlider().setValue(previous);
        stateManager.resizeWidgets();
        stateManager.endUiScaleConfirmation();
        // Disk already holds the previous scale (saved in applySettings), so no save needed.
        System.out.println("UI scale reverted to " + previous + "x");
    }

    /** Called once per frame while the settings menu is open; auto-reverts on timeout. */
    public void tickUiScaleConfirmation() {
        if (stateManager.isUiScaleConfirmExpired()) {
            revertUiScale();
        }
    }
    
    /** What closing does (the overlay closes itself); nothing until one is installed. */
    private Runnable closer = () -> { };

    public void setCloser(Runnable closer) {
        this.closer = closer == null ? () -> { } : closer;
    }

    /** Back: drops what was not applied and closes the sheet; the menu underneath comes back. */
    public void goBack() {
        // Discard any un-applied UI-scale change so a stale pending value doesn't
        // linger on the slider the next time settings is opened.
        if (stateManager.getUiScaleSlider() != null) {
            stateManager.getUiScaleSlider().setValue(settings.getUiScale());
        }
        stateManager.closeAllDropdowns();
        closer.run();
    }

    // ===== BUTTON CALLBACK METHODS =====
    
    /**
     * Callback for when resolution selection changes.
     */
    public void onResolutionChange() {
        int newIndex = stateManager.getResolutionButton().selectedIndex();
        settings.setResolutionByIndex(newIndex);
        stateManager.setSelectedResolutionIndex(newIndex);
    }

    /**
     * Callback for when crosshair style selection changes.
     */
    public void onCrosshairStyleChange() {
        int newIndex = stateManager.getCrosshairStyleButton().selectedIndex();
        settings.setCrosshairStyle(com.stonebreak.ui.settingsMenu.config.SettingsConfig.CROSSHAIR_STYLES[newIndex]);
        stateManager.setSelectedCrosshairStyleIndex(newIndex);
    }
    
    /**
     * Callback for when volume slider value changes.
     */
    public void onVolumeChange(Float newVolume) {
        settings.setMasterVolume(newVolume);
    }

    /**
     * Callback for when the music volume slider value changes. Applied live (unlike master
     * volume, which waits for Apply) since music is audibly playing while the user drags it.
     */
    public void onMusicVolumeChange(Float newVolume) {
        settings.setMusicVolume(newVolume);
        SettingsEffects.musicVolume(newVolume);
    }

    /**
     * Toggles background music on/off, applying live so the change is heard immediately.
     */
    public void toggleMusic() {
        boolean now = !settings.getMusicEnabled();
        settings.setMusicEnabled(now);
        SettingsEffects.musicEnabled(now);
        System.out.println("Music toggled to: " + (now ? "ON" : "OFF"));
    }

    /**
     * Callback for when crosshair size slider value changes.
     */
    public void onCrosshairSizeChange(Float newSize) {
        settings.setCrosshairSize(newSize);
    }

    /**
     * Callback for when render-distance slider value changes. Stores in settings;
     * world config is pushed on Apply.
     */
    public void onRenderDistanceChange(Float newValue) {
        settings.setRenderDistance(Math.round(newValue));
    }

    /**
     * Callback for when the vertical-render-distance slider changes (blocks; snapped to whole cubes). Stored in
     * settings; the streaming ellipsoid is resized on Apply.
     */
    public void onVerticalRenderDistanceChange(Float newValue) {
        settings.setVerticalRenderDistance(Math.round(newValue));
    }

    /**
     * Callback for when LOD-distance slider value changes. Stores in settings;
     * world config is pushed on Apply.
     */
    public void onLodDistanceChange(Float newValue) {
        settings.setLodDistance(Math.round(newValue));
    }

    /**
     * Toggles the distant-terrain LOD system on/off. Applies to the live world
     * config immediately so the player sees the change without pressing Apply;
     * persistence still waits for Apply / save.
     */
    public void toggleLodEnabled() {
        boolean now = !settings.getLodEnabled();
        settings.setLodEnabled(now);
        SettingsEffects.lodEnabled(now);
        System.out.println("Distant Terrain LOD toggled to: " + (now ? "ON" : "OFF"));
    }

    /**
     * Toggles VSync. The cap-based limiter picks up the new setting on the
     * next frame; we also push the change to GLFW so the log line and any
     * future driver-level fallback stays in sync.
     */
    public void toggleVsync() {
        boolean now = !settings.isVsyncEnabled();
        settings.setVsyncEnabled(now);
        SettingsEffects.vsync();
    }

    /**
     * Callback for when the Max FPS slider value changes. The manual frame
     * limiter reads {@code Settings.getMaxFps()} every frame, so this takes
     * effect live; persistence still waits for Apply / save.
     */
    public void onMaxFpsChange(Float newValue) {
        settings.setMaxFps(Math.round(newValue));
    }

    /**
     * Toggles the leaf transparency setting.
     */
    public void toggleLeafTransparency() {
        boolean currentValue = settings.getLeafTransparency();
        settings.setLeafTransparency(!currentValue);
        System.out.println("Leaf transparency toggled to: " + (!currentValue ? "ON" : "OFF"));
        // Refreshes leaf definitions (no GL disposal) and remeshes, so the world behind the menu updates.
        SettingsEffects.leafTransparency();
    }

    /**
     * Toggles floating player name tags above remote players in multiplayer.
     */
    public void togglePlayerNameTags() {
        boolean currentValue = settings.getPlayerNameTagsEnabled();
        settings.setPlayerNameTagsEnabled(!currentValue);
        System.out.println("Player name tags toggled to: " + (!currentValue ? "ON" : "OFF"));
    }

    /**
     * Toggles freezing the singleplayer world while the pause menu is open (off: the world keeps
     * running behind the menu, as in multiplayer). Never applies to a hosted world.
     */
    public void togglePauseWorld() {
        settings.setPauseSingleplayerWorld(!settings.getPauseSingleplayerWorld());
    }

    /**
     * Toggles whether hiding the HUD (F1) also hides the first-person arm and held item.
     */
    public void toggleHideArmWithHud() {
        settings.setHideArmWithHud(!settings.getHideArmWithHud());
    }

    /**
     * Toggles the main menu's live world backdrop (a simulated world flown by a drone camera).
     */
    public void toggleLiveMenuBackground() {
        settings.setLiveMenuBackground(!settings.getLiveMenuBackground());
    }

    /**
     * Toggles the water shader setting.
     */
    public void toggleWaterShader() {
        boolean currentValue = settings.getWaterShaderEnabled();
        settings.setWaterShaderEnabled(!currentValue);
        System.out.println("Water animation toggled to: " + (!currentValue ? "ON" : "OFF"));
    }

    /** The clouds dropdown's pick (off, low, medium, high). Applies live. */
    public void onCloudQualityChange() {
        applyCloudQuality(stateManager.getCloudsButton().selectedIndex());
    }

    public void applyCloudQuality(int index) {
        settings.setCloudQuality(com.stonebreak.rendering.gameWorld.clouds.CloudQuality.values()[index].name());
    }

    /**
     * Toggles the god rays post-processing effect.
     */
    public void toggleGodRays() {
        boolean currentValue = settings.getGodRaysEnabled();
        settings.setGodRaysEnabled(!currentValue);
        System.out.println("God rays toggled to: " + (!currentValue ? "ON" : "OFF"));
    }

    /**
     * Toggles the sun's glow: the aureole round it, the land haze that matches it and the god rays.
     */
    public void toggleBloom() {
        boolean now = !settings.getBloomEnabled();
        settings.setBloomEnabled(now);
        System.out.println("Bloom toggled to: " + (now ? "ON" : "OFF"));
    }

    /** Toggles screen-space ambient occlusion (the engine post stack's, over the terrain's ambient light). */
    public void toggleAmbientOcclusion() {
        settings.setAmbientOcclusionEnabled(!settings.getAmbientOcclusionEnabled());
    }

    /** The anti-aliasing dropdown's pick (off, FXAA, SMAA, TAA). Applies live. */
    public void onAntiAliasingChange() {
        applyAntiAliasing(stateManager.getAntiAliasingButton().selectedIndex());
    }

    public void applyAntiAliasing(int index) {
        settings.setAntiAliasing(com.stonebreak.config.Settings.ANTI_ALIASING_MODES[index]);
    }

    /** The tone-mapping dropdown's pick (ACES, AgX). Applies live. */
    public void onToneMappingChange() {
        applyToneMapping(stateManager.getToneMappingButton().selectedIndex());
    }

    public void applyToneMapping(int index) {
        settings.setToneMapping(com.stonebreak.config.Settings.TONE_MAPPINGS[index]);
    }

    /**
     * Toggles the shadow rendering setting.
     */
    public void toggleShadows() {
        boolean currentValue = settings.getShadowsEnabled();
        settings.setShadowsEnabled(!currentValue);
        System.out.println("Shadows toggled to: " + (!currentValue ? "ON" : "OFF"));
    }

    /**
     * Callback for when the shadow quality dropdown selection changes. The shadow
     * pass reads the setting live each frame and rebuilds its depth maps as needed,
     * so this applies immediately; persistence still waits for Apply / save.
     */
    public void onLodQualityChange() {
        applyLodQuality(stateManager.getLodQualityButton().selectedIndex());
    }

    /**
     * Stores the LOD quality preset and pushes it to the live world config, so
     * the ring re-levels immediately (band changes cross-fade node by node);
     * persistence still waits for Apply / save.
     */
    public void applyLodQuality(int index) {
        String value = com.stonebreak.ui.settingsMenu.config.SettingsConfig.LOD_QUALITY_VALUES[index];
        settings.setLodQuality(value);
        stateManager.setSelectedLodQualityIndex(index);
        SettingsEffects.lodQuality(value);
    }

    public void onShadowQualityChange() {
        int newIndex = stateManager.getShadowQualityButton().selectedIndex();
        settings.setShadowQuality(com.stonebreak.ui.settingsMenu.config.SettingsConfig.SHADOW_QUALITY_VALUES[newIndex]);
        stateManager.setSelectedShadowQualityIndex(newIndex);
    }

    /**
     * Callback for when the shadow distance slider value changes. Read live by the
     * shadow pass, so it applies on the next frame; persistence waits for Apply.
     */
    public void onShadowDistanceChange(Float newValue) {
        settings.setShadowDistance(Math.round(newValue));
    }

    /** Max light sources slider (its value is a notch); read live by the light selection, so it shows on the next frame. */
    public void onMaxLightSourcesChange(Float notch) {
        settings.setMaxLightSources(com.stonebreak.ui.settingsMenu.config.SettingsConfig.lightSourcesAt(notch));
    }

    /** Toggles particle FX; read live by the world's FX pass (switching off clears every effect). */
    public void toggleParticles() {
        settings.setParticlesEnabled(!settings.getParticlesEnabled());
    }

    /** Particle density slider (percent); read live, new FX start at it and ambient FX follow. */
    public void onParticleDensityChange(Float percent) {
        settings.setParticleDensity(Math.round(percent / 5f) * 5f / 100f);
    }

    /** Toggles rounded leaf edges (off by default); loaded cubes re-mesh so the change shows at once. */
    public void toggleCosmeticShapes() {
        boolean now = !settings.getCosmeticShapes();
        settings.setCosmeticShapes(now);
        System.out.println("Cosmetic shapes toggled to: " + (now ? "ON" : "OFF"));
        SettingsEffects.cosmeticShapes();
    }

    /**
     * Toggles baked smooth lighting (per-vertex AO + soft sky gradients). The
     * setter pushes the flag to the engine mesh sampler; loaded chunks are then
     * rebuilt so the change is visible immediately, mirroring leaf transparency.
     */
    public void toggleSmoothLighting() {
        boolean now = !settings.getSmoothLightingEnabled();
        settings.setSmoothLightingEnabled(now);
        System.out.println("Smooth lighting toggled to: " + (now ? "ON" : "OFF"));
        SettingsEffects.smoothLighting();
    }

    /**
     * Callback for when the UI scale slider value changes. Intentionally does NOT
     * apply the change live — the slider's value is treated as a pending request
     * that is only committed (with a confirmation popup) when the user hits Apply.
     * The displayed label tracks the slider value via {@code StateManager.refreshLabels}.
     */
    public void onUiScaleChange(Float newScale) {
        // No-op: deferred until Apply. See maybeBeginUiScaleConfirmation().
    }
}