package com.stonebreak.ui.settingsMenu.managers;

import com.stonebreak.ui.controls.Button;
import com.stonebreak.ui.controls.Choice;
import com.stonebreak.ui.controls.Control;
import com.stonebreak.ui.controls.Slider;
import com.stonebreak.ui.controls.TaggedButton;
import com.stonebreak.config.Settings;
import com.stonebreak.ui.settingsMenu.config.CategoryState;
import com.stonebreak.ui.settingsMenu.config.SettingsConfig;

import java.util.ArrayList;
import java.util.List;

/**
 * Holds the controls and navigation state for the settings menu.
 * Pure state — no rendering, no GL, no NanoVG. Handlers and the UI host read
 * and mutate these fields; the shipped document lays them out.
 */
public final class StateManager {

    private final Settings settings;

    // ─────────────────────────────────────────────── Controls
    private Button applyButton;
    private Button backButton;
    private Choice resolutionButton;
    private Choice crosshairStyleButton;
    private Slider volumeSlider;
    private Slider musicVolumeSlider;
    private Button musicEnabledButton;
    private Slider crosshairSizeSlider;
    private Button playerNameTagsButton;
    private Button pauseWorldButton;
    private Button hideArmWithHudButton;
    private Button liveMenuBackgroundButton;
    private Button leafTransparencyButton;
    private Button cosmeticShapesButton;
    private Button waterShaderButton;
    private Choice cloudsButton;
    private Button godRaysButton;
    private Button bloomButton;
    private Button ambientOcclusionButton;
    private Choice antiAliasingButton;
    private Choice toneMappingButton;
    private Button shadowsButton;
    private Choice shadowQualityButton;
    private Slider shadowDistanceSlider;
    private Slider maxLightSourcesSlider;
    private Button smoothLightingButton;
    private Button particlesButton;
    private Slider particleDensitySlider;
    private Slider renderDistanceSlider;
    private Slider verticalRenderDistanceSlider;
    private Slider lodDistanceSlider;
    private Button lodEnabledButton;
    private Choice lodQualityButton;
    private Button vsyncButton;
    private Slider maxFpsSlider;
    private Slider uiScaleSlider;

    // Confirmation popup shown after applying a UI-scale change (Keep / Revert).
    private Button keepUiScaleButton;
    private Button revertUiScaleButton;

    private List<TaggedButton<CategoryState>> categoryButtons;

    // ─────────────────────────────────────────────── Rows

    /** The control a setting row shows, or null for the virtual Apply/Back rows. */
    public Control widget(CategoryState.SettingType type) {
        return switch (type) {
            case RESOLUTION       -> resolutionButton;
            case VOLUME           -> volumeSlider;
            case MUSIC_VOLUME     -> musicVolumeSlider;
            case MUSIC_ENABLED    -> musicEnabledButton;
            case CROSSHAIR_STYLE  -> crosshairStyleButton;
            case CROSSHAIR_SIZE   -> crosshairSizeSlider;
            case PLAYER_NAME_TAGS -> playerNameTagsButton;
            case PAUSE_WORLD      -> pauseWorldButton;
            case HIDE_ARM_WITH_HUD -> hideArmWithHudButton;
            case LIVE_MENU_BACKGROUND -> liveMenuBackgroundButton;
            case LEAF_TRANSPARENCY -> leafTransparencyButton;
            case COSMETIC_SHAPES -> cosmeticShapesButton;
            case WATER_SHADER     -> waterShaderButton;
            case CLOUD_QUALITY    -> cloudsButton;
            case GOD_RAYS         -> godRaysButton;
            case BLOOM            -> bloomButton;
            case AMBIENT_OCCLUSION -> ambientOcclusionButton;
            case ANTI_ALIASING    -> antiAliasingButton;
            case TONE_MAPPING     -> toneMappingButton;
            case SHADOWS          -> shadowsButton;
            case SHADOW_QUALITY   -> shadowQualityButton;
            case SHADOW_DISTANCE  -> shadowDistanceSlider;
            case MAX_LIGHT_SOURCES -> maxLightSourcesSlider;
            case SMOOTH_LIGHTING  -> smoothLightingButton;
            case PARTICLES        -> particlesButton;
            case PARTICLE_DENSITY -> particleDensitySlider;
            case RENDER_DISTANCE  -> renderDistanceSlider;
            case VERTICAL_RENDER_DISTANCE -> verticalRenderDistanceSlider;
            case LOD_DISTANCE     -> lodDistanceSlider;
            case LOD_ENABLED      -> lodEnabledButton;
            case LOD_QUALITY      -> lodQualityButton;
            case VSYNC            -> vsyncButton;
            case MAX_FPS          -> maxFpsSlider;
            case UI_SCALE         -> uiScaleSlider;
            default -> null;
        };
    }

    /** The open dropdown (at most one is), or null. */
    public Choice openDropdown() {
        for (Choice d : new Choice[]{resolutionButton, crosshairStyleButton,
                shadowQualityButton, lodQualityButton, antiAliasingButton, toneMappingButton, cloudsButton}) {
            if (d != null && d.isOpen()) return d;
        }
        return null;
    }

    /** Every slider, for drag routing. */
    public Slider[] sliders() {
        return new Slider[]{volumeSlider, musicVolumeSlider, crosshairSizeSlider, shadowDistanceSlider,
                maxLightSourcesSlider, particleDensitySlider,
                renderDistanceSlider, verticalRenderDistanceSlider, lodDistanceSlider, maxFpsSlider, uiScaleSlider};
    }

    // ─────────────────────────────────────────────── UI-scale confirmation

    /** The confirmation's first line ("New scale: 1.5x"). */
    public String uiScalePendingText() {
        return String.format("New scale: %.1fx", uiScaleSlider.value());
    }

    /** The confirmation's countdown line. */
    public String uiScaleCountdownText() {
        return "Reverting to " + String.format("%.1f", uiScalePreviousScale) + "x in " + getUiScaleConfirmSecondsLeft() + "s";
    }
    /** Seconds the "keep this scale?" popup waits before auto-reverting. */
    private static final long UI_SCALE_CONFIRM_MS = 10_000L;
    private boolean uiScaleConfirmActive = false;
    private float uiScalePreviousScale = 1.0f;
    private long uiScaleConfirmDeadlineMs = 0L;
    /** The countdown's clock (wall time; tests pin it). */
    private java.util.function.LongSupplier clock = System::currentTimeMillis;

    // ─────────────────────────────────────────────── Navigation state
    private CategoryState selectedCategory = CategoryState.GENERAL;
    private int selectedSettingInCategory = 0;

    private int selectedResolutionIndex = 0;
    private int selectedCrosshairStyleIndex = 0;
    private int selectedShadowQualityIndex = 1;
    private int selectedLodQualityIndex = 1;

    public StateManager(Settings settings) {
        this.settings = settings;
        initSettingsState();
        initCategoryButtons();
        initSettingWidgets();
    }

    // ─────────────────────────────────────────────── Initialization

    private void initSettingsState() {
        selectedResolutionIndex = settings.getCurrentResolutionIndex();
        selectedCrosshairStyleIndex = SettingsConfig.findCrosshairStyleIndex(settings.getCrosshairStyle());
        selectedShadowQualityIndex = SettingsConfig.findShadowQualityIndex(settings.getShadowQuality());
        selectedLodQualityIndex = SettingsConfig.findLodQualityIndex(settings.getLodQuality());
    }

    private void initCategoryButtons() {
        categoryButtons = new ArrayList<>();
        for (CategoryState category : CategoryState.values()) {
            categoryButtons.add(new TaggedButton<>(category, category.getDisplayName()));
        }
    }

    public void initSettingWidgets() {
        applyButton = new Button("Apply Settings");
        backButton = new Button("Back");

        resolutionButton = new Choice("Resolution", resolutionNames());
        resolutionButton.setSelectedIndex(selectedResolutionIndex);

        crosshairStyleButton = new Choice("Crosshair", SettingsConfig.CROSSHAIR_STYLE_NAMES);
        crosshairStyleButton.setSelectedIndex(selectedCrosshairStyleIndex);

        volumeSlider = new Slider("Master Volume",
                SettingsConfig.MIN_VOLUME, SettingsConfig.MAX_VOLUME, settings.getMasterVolume(), true);

        musicVolumeSlider = new Slider("Music Volume",
                SettingsConfig.MIN_VOLUME, SettingsConfig.MAX_VOLUME, settings.getMusicVolume(), true);

        musicEnabledButton = new Button(musicEnabledLabel());

        crosshairSizeSlider = new Slider("Crosshair Size",
                SettingsConfig.MIN_CROSSHAIR_SIZE, SettingsConfig.MAX_CROSSHAIR_SIZE, settings.getCrosshairSize(), true);

        playerNameTagsButton = new Button(playerNameTagsLabel());
        pauseWorldButton = new Button(pauseWorldLabel());
        hideArmWithHudButton = new Button(hideArmWithHudLabel());
        liveMenuBackgroundButton = new Button(liveMenuBackgroundLabel());

        leafTransparencyButton = new Button(leafTransparencyLabel());
        cosmeticShapesButton = new Button(cosmeticShapesLabel());
        waterShaderButton = new Button(waterShaderLabel());
        cloudsButton = new Choice("Clouds", SettingsConfig.CLOUD_QUALITY_NAMES);
        cloudsButton.setSelectedIndex(cloudQualityIndex());
        godRaysButton = new Button(godRaysLabel());
        bloomButton = new Button(bloomLabel());
        ambientOcclusionButton = new Button(ambientOcclusionLabel());
        antiAliasingButton = new Choice("Anti-Aliasing", SettingsConfig.ANTI_ALIASING_NAMES);
        antiAliasingButton.setSelectedIndex(antiAliasingIndex());
        toneMappingButton = new Choice("Tone Mapping", SettingsConfig.TONE_MAPPING_NAMES);
        toneMappingButton.setSelectedIndex(toneMappingIndex());
        shadowsButton = new Button(shadowsLabel());

        shadowQualityButton = new Choice("Shadow Quality", SettingsConfig.SHADOW_QUALITY_NAMES);
        shadowQualityButton.setSelectedIndex(selectedShadowQualityIndex);

        shadowDistanceSlider = new Slider(shadowDistanceLabel(),
                SettingsConfig.MIN_SHADOW_DISTANCE, SettingsConfig.MAX_SHADOW_DISTANCE,
                settings.getShadowDistance(), false);

        maxLightSourcesSlider = new Slider(maxLightSourcesLabel(),
                0, SettingsConfig.MAX_LIGHT_SOURCES_NOTCH,
                SettingsConfig.lightSourcesNotch(settings.getMaxLightSources()), false);

        smoothLightingButton = new Button(smoothLightingLabel());

        particlesButton = new Button(particlesLabel());
        particleDensitySlider = new Slider(particleDensityLabel(),
                SettingsConfig.MIN_PARTICLE_DENSITY, SettingsConfig.MAX_PARTICLE_DENSITY,
                Math.round(settings.getParticleDensity() * 100f), false);

        renderDistanceSlider = new Slider(renderDistanceLabel(),
                SettingsConfig.MIN_RENDER_DISTANCE, SettingsConfig.MAX_RENDER_DISTANCE,
                settings.getRenderDistance(), false);

        verticalRenderDistanceSlider = new Slider(verticalRenderDistanceLabel(),
                SettingsConfig.MIN_VERTICAL_RENDER_DISTANCE, SettingsConfig.MAX_VERTICAL_RENDER_DISTANCE,
                settings.getVerticalRenderDistance(), false);

        lodDistanceSlider = new Slider(lodDistanceLabel(),
                SettingsConfig.MIN_LOD_DISTANCE, SettingsConfig.MAX_LOD_DISTANCE,
                settings.getLodDistance(), false);

        lodEnabledButton = new Button(lodEnabledLabel());

        lodQualityButton = new Choice("LOD Quality", SettingsConfig.LOD_QUALITY_NAMES);
        lodQualityButton.setSelectedIndex(selectedLodQualityIndex);
        vsyncButton = new Button(vsyncLabel());

        maxFpsSlider = new Slider(maxFpsLabel(),
                SettingsConfig.MIN_MAX_FPS, SettingsConfig.MAX_MAX_FPS,
                settings.getMaxFps(), false);

        uiScaleSlider = new Slider("UI Scale",
                SettingsConfig.MIN_UI_SCALE, SettingsConfig.MAX_UI_SCALE, settings.getUiScale(), false);

        keepUiScaleButton   = new Button("Keep");
        revertUiScaleButton = new Button("Revert");
    }

    /**
     * Attach the action callbacks after construction. Keeps the state manager
     * free of behavioral logic.
     */
    public void setCallbacks(Runnable applyAction, Runnable backAction, Runnable resolutionAction,
                             Runnable crosshairStyleAction,
                             java.util.function.Consumer<Float> volumeAction,
                             java.util.function.Consumer<Float> musicVolumeAction,
                             Runnable musicEnabledAction,
                             java.util.function.Consumer<Float> crosshairSizeAction,
                             Runnable playerNameTagsAction,
                             Runnable pauseWorldAction,
                             Runnable hideArmWithHudAction,
                             Runnable liveMenuBackgroundAction,
                             Runnable leafTransparencyAction, Runnable cosmeticShapesAction,
                             Runnable waterShaderAction,
                             Runnable cloudsAction, Runnable godRaysAction, Runnable bloomAction,
                             Runnable ambientOcclusionAction, Runnable antiAliasingAction,
                             Runnable toneMappingAction, Runnable shadowsAction,
                             Runnable shadowQualityAction,
                             java.util.function.Consumer<Float> shadowDistanceAction,
                             java.util.function.Consumer<Float> maxLightSourcesAction,
                             Runnable smoothLightingAction,
                             Runnable particlesAction,
                             java.util.function.Consumer<Float> particleDensityAction,
                             java.util.function.Consumer<Float> renderDistanceAction,
                             java.util.function.Consumer<Float> verticalRenderDistanceAction,
                             java.util.function.Consumer<Float> lodDistanceAction,
                             Runnable lodEnabledAction,
                             Runnable lodQualityAction,
                             Runnable vsyncAction,
                             java.util.function.Consumer<Float> maxFpsAction,
                             java.util.function.Consumer<Float> uiScaleAction,
                             Runnable keepUiScaleAction,
                             Runnable revertUiScaleAction) {
        applyButton.setOnClick(applyAction);
        backButton.setOnClick(backAction);
        resolutionButton.setOnSelectionChanged(resolutionAction);
        crosshairStyleButton.setOnSelectionChanged(crosshairStyleAction);
        volumeSlider.setOnChange(volumeAction);
        musicVolumeSlider.setOnChange(musicVolumeAction);
        musicEnabledButton.setOnClick(musicEnabledAction);
        crosshairSizeSlider.setOnChange(crosshairSizeAction);
        playerNameTagsButton.setOnClick(playerNameTagsAction);
        pauseWorldButton.setOnClick(pauseWorldAction);
        hideArmWithHudButton.setOnClick(hideArmWithHudAction);
        liveMenuBackgroundButton.setOnClick(liveMenuBackgroundAction);
        leafTransparencyButton.setOnClick(leafTransparencyAction);
        cosmeticShapesButton.setOnClick(cosmeticShapesAction);
        waterShaderButton.setOnClick(waterShaderAction);
        cloudsButton.setOnSelectionChanged(cloudsAction);
        godRaysButton.setOnClick(godRaysAction);
        bloomButton.setOnClick(bloomAction);
        ambientOcclusionButton.setOnClick(ambientOcclusionAction);
        antiAliasingButton.setOnSelectionChanged(antiAliasingAction);
        toneMappingButton.setOnSelectionChanged(toneMappingAction);
        shadowsButton.setOnClick(shadowsAction);
        shadowQualityButton.setOnSelectionChanged(shadowQualityAction);
        shadowDistanceSlider.setOnChange(shadowDistanceAction);
        maxLightSourcesSlider.setOnChange(maxLightSourcesAction);
        smoothLightingButton.setOnClick(smoothLightingAction);
        particlesButton.setOnClick(particlesAction);
        particleDensitySlider.setOnChange(particleDensityAction);
        renderDistanceSlider.setOnChange(renderDistanceAction);
        verticalRenderDistanceSlider.setOnChange(verticalRenderDistanceAction);
        lodDistanceSlider.setOnChange(lodDistanceAction);
        lodEnabledButton.setOnClick(lodEnabledAction);
        lodQualityButton.setOnSelectionChanged(lodQualityAction);
        vsyncButton.setOnClick(vsyncAction);
        maxFpsSlider.setOnChange(maxFpsAction);
        uiScaleSlider.setOnChange(uiScaleAction);
        keepUiScaleButton.setOnClick(keepUiScaleAction);
        revertUiScaleButton.setOnClick(revertUiScaleAction);

        for (TaggedButton<CategoryState> button : categoryButtons) {
            CategoryState category = button.tag();
            button.setOnClick(() -> setSelectedCategory(category));
        }
    }

    private String[] resolutionNames() {
        int[][] resolutions = settings.getAvailableResolutions();
        String[] out = new String[resolutions.length];
        for (int i = 0; i < resolutions.length; i++) {
            String size = resolutions[i][0] + "x" + resolutions[i][1];
            out[i] = Settings.isCustomResolution(i) ? "Custom (" + size + ")" : size;
        }
        return out;
    }

    /** The window can be resized while the menu is open: the list and its selection follow the setting. */
    private void refreshResolution() {
        resolutionButton.setItems(resolutionNames());
        selectedResolutionIndex = settings.getCurrentResolutionIndex();
        resolutionButton.setSelectedIndex(selectedResolutionIndex);
        resolutionButton.setText("Resolution: " + settings.getCurrentResolutionString());
    }

    // ─────────────────────────────────────────────── Category state

    public void closeAllDropdowns() {
        if (resolutionButton != null) resolutionButton.close();
        if (crosshairStyleButton != null) crosshairStyleButton.close();
        if (shadowQualityButton != null) shadowQualityButton.close();
        if (lodQualityButton != null) lodQualityButton.close();
        if (antiAliasingButton != null) antiAliasingButton.close();
        if (toneMappingButton != null) toneMappingButton.close();
        if (cloudsButton != null) cloudsButton.close();
    }

    public void setSelectedCategory(CategoryState category) {
        this.selectedCategory = category;
        this.selectedSettingInCategory = 0;
        closeAllDropdowns();
    }

    public void navigateToNextCategory() {
        int next = (selectedCategory.getIndex() + 1) % CategoryState.values().length;
        setSelectedCategory(CategoryState.fromIndex(next));
    }

    public void navigateToPreviousCategory() {
        int length = CategoryState.values().length;
        int prev = (selectedCategory.getIndex() - 1 + length) % length;
        setSelectedCategory(CategoryState.fromIndex(prev));
    }

    public void navigateToNextSettingInCategory() {
        CategoryState.SettingType[] s = selectedCategory.getSettings();
        if (s.length > 0) selectedSettingInCategory = (selectedSettingInCategory + 1) % (s.length + 2);
    }

    public void navigateToPreviousSettingInCategory() {
        CategoryState.SettingType[] s = selectedCategory.getSettings();
        if (s.length > 0) {
            int mod = s.length + 2;
            selectedSettingInCategory = (selectedSettingInCategory - 1 + mod) % mod;
        }
    }

    // ─────────────────────────────────────────────── Label refresh

    public void refreshLabels() {
        refreshResolution();
        crosshairStyleButton.setText("Crosshair: " + SettingsConfig.CROSSHAIR_STYLE_NAMES[selectedCrosshairStyleIndex]);
        musicEnabledButton.setText(musicEnabledLabel());
        playerNameTagsButton.setText(playerNameTagsLabel());
        pauseWorldButton.setText(pauseWorldLabel());
        hideArmWithHudButton.setText(hideArmWithHudLabel());
        liveMenuBackgroundButton.setText(liveMenuBackgroundLabel());
        leafTransparencyButton.setText(leafTransparencyLabel());
        cosmeticShapesButton.setText(cosmeticShapesLabel());
        waterShaderButton.setText(waterShaderLabel());
        cloudsButton.setText(cloudsLabel());
        godRaysButton.setText(godRaysLabel());
        bloomButton.setText(bloomLabel());
        ambientOcclusionButton.setText(ambientOcclusionLabel());
        antiAliasingButton.setText(antiAliasingLabel());
        toneMappingButton.setText(toneMappingLabel());
        shadowsButton.setText(shadowsLabel());
        shadowQualityButton.setText("Shadow Quality: " + SettingsConfig.SHADOW_QUALITY_NAMES[selectedShadowQualityIndex]);
        shadowDistanceSlider.setLabel(shadowDistanceLabel());
        maxLightSourcesSlider.setLabel(maxLightSourcesLabel());
        smoothLightingButton.setText(smoothLightingLabel());
        particlesButton.setText(particlesLabel());
        particleDensitySlider.setLabel(particleDensityLabel());
        renderDistanceSlider.setLabel(renderDistanceLabel());
        verticalRenderDistanceSlider.setLabel(verticalRenderDistanceLabel());
        lodDistanceSlider.setLabel(lodDistanceLabel());
        lodEnabledButton.setText(lodEnabledLabel());
        lodQualityButton.setText("LOD Quality: " + SettingsConfig.LOD_QUALITY_NAMES[selectedLodQualityIndex]);
        vsyncButton.setText(vsyncLabel());
        maxFpsSlider.setLabel(maxFpsLabel());
        uiScaleSlider.setLabel(uiScaleLabel());
    }

    private String musicEnabledLabel() {
        return "Music: " + (settings.getMusicEnabled() ? "ON" : "OFF");
    }

    private String playerNameTagsLabel() {
        return "Player Name Tags: " + (settings.getPlayerNameTagsEnabled() ? "ON" : "OFF");
    }

    private String pauseWorldLabel() {
        return "Pause World (Singleplayer): " + (settings.getPauseSingleplayerWorld() ? "ON" : "OFF");
    }

    private String hideArmWithHudLabel() {
        return "Hide Arm With HUD: " + (settings.getHideArmWithHud() ? "ON" : "OFF");
    }

    private String liveMenuBackgroundLabel() {
        return "Live Menu Background: " + (settings.getLiveMenuBackground() ? "ON" : "OFF");
    }

    private String cosmeticShapesLabel() {
        return "Cosmetic Shapes: " + (settings.getCosmeticShapes() ? "ON" : "OFF");
    }

    private String leafTransparencyLabel() {
        return "Leaf Transparency: " + (settings.getLeafTransparency() ? "ON" : "OFF");
    }

    private String waterShaderLabel() {
        return "Water Animation: " + (settings.getWaterShaderEnabled() ? "ON" : "OFF");
    }

    private String cloudsLabel() {
        return "Clouds: " + SettingsConfig.CLOUD_QUALITY_NAMES[cloudQualityIndex()];
    }

    private int cloudQualityIndex() {
        return com.stonebreak.rendering.gameWorld.clouds.CloudQuality.parse(settings.getCloudQuality()).ordinal();
    }

    private String godRaysLabel() {
        return "God Rays: " + (settings.getGodRaysEnabled() ? "ON" : "OFF");
    }

    private String bloomLabel() {
        return "Bloom: " + (settings.getBloomEnabled() ? "ON" : "OFF");
    }

    private String ambientOcclusionLabel() {
        return "Ambient Occlusion: " + (settings.getAmbientOcclusionEnabled() ? "ON" : "OFF");
    }

    private String antiAliasingLabel() {
        return "Anti-Aliasing: " + SettingsConfig.ANTI_ALIASING_NAMES[antiAliasingIndex()];
    }

    private String toneMappingLabel() {
        return "Tone Mapping: " + SettingsConfig.TONE_MAPPING_NAMES[toneMappingIndex()];
    }

    private int antiAliasingIndex() {
        return SettingsConfig.indexOf(com.stonebreak.config.Settings.ANTI_ALIASING_MODES, settings.getAntiAliasing());
    }

    private int toneMappingIndex() {
        return SettingsConfig.indexOf(com.stonebreak.config.Settings.TONE_MAPPINGS, settings.getToneMapping());
    }

    private String shadowsLabel() {
        return "Shadows: " + (settings.getShadowsEnabled() ? "ON" : "OFF");
    }

    private String shadowDistanceLabel() {
        return "Shadow Distance: " + settings.getShadowDistance() + " blocks";
    }

    private String maxLightSourcesLabel() {
        return "Max Light Sources: " + settings.getMaxLightSources();
    }

    private String smoothLightingLabel() {
        return "Smooth Lighting: " + (settings.getSmoothLightingEnabled() ? "ON" : "OFF");
    }

    private String particlesLabel() {
        return "Particles: " + (settings.getParticlesEnabled() ? "ON" : "OFF");
    }

    private String particleDensityLabel() {
        return "Particle Density: " + Math.round(settings.getParticleDensity() * 100f) + "%";
    }

    private String verticalRenderDistanceLabel() {
        return "Vertical Render Distance: " + settings.getVerticalRenderDistance() + " blocks";
    }

    private String renderDistanceLabel() {
        return "Render Distance: " + settings.getRenderDistance() + " chunks";
    }

    private String lodDistanceLabel() {
        return "LOD Distance: " + settings.getLodDistance() + " chunks";
    }

    private String lodEnabledLabel() {
        return "Distant Terrain LOD: " + (settings.getLodEnabled() ? "ON" : "OFF");
    }

    private String vsyncLabel() {
        return "VSync: " + (settings.isVsyncEnabled() ? "ON" : "OFF");
    }

    private String maxFpsLabel() {
        return "Max FPS: " + (settings.isMaxFpsUnlimited() ? "Unlimited" : settings.getMaxFps());
    }

    private String uiScaleLabel() {
        // Show the pending (slider) value so the user sees what Apply will commit,
        // even though the change is not applied to the live UI until then.
        float pending = uiScaleSlider != null ? uiScaleSlider.value() : settings.getUiScale();
        return "UI Scale: " + String.format("%.1f", pending) + "x";
    }

    // ─────────────────────────────────────────────── UI-scale confirmation

    /** Begins the keep/revert countdown, remembering the scale to fall back to. */
    public void startUiScaleConfirmation(float previousScale) {
        this.uiScalePreviousScale = previousScale;
        this.uiScaleConfirmActive = true;
        this.uiScaleConfirmDeadlineMs = clock.getAsLong() + UI_SCALE_CONFIRM_MS;
    }

    /** Test seam: the clock the UI-scale countdown reads. */
    public void setClock(java.util.function.LongSupplier clock) {
        this.clock = clock;
    }

    public void endUiScaleConfirmation() {
        this.uiScaleConfirmActive = false;
    }

    public boolean isUiScaleConfirmActive() { return uiScaleConfirmActive; }
    public float getUiScalePreviousScale() { return uiScalePreviousScale; }

    /** Whole seconds remaining before auto-revert (never negative). */
    public int getUiScaleConfirmSecondsLeft() {
        long remaining = uiScaleConfirmDeadlineMs - clock.getAsLong();
        return (int) Math.max(0, Math.ceil(remaining / 1000.0));
    }

    public boolean isUiScaleConfirmExpired() {
        return uiScaleConfirmActive && clock.getAsLong() >= uiScaleConfirmDeadlineMs;
    }

    // ─────────────────────────────────────────────── Getters / setters

    public CategoryState getSelectedCategory() { return selectedCategory; }
    public int getSelectedSettingInCategory() { return selectedSettingInCategory; }
    public void setSelectedSettingInCategory(int i) { this.selectedSettingInCategory = i; }


    public int getSelectedResolutionIndex() { return selectedResolutionIndex; }
    public void setSelectedResolutionIndex(int i) { this.selectedResolutionIndex = i; }

    public int getSelectedCrosshairStyleIndex() { return selectedCrosshairStyleIndex; }
    public void setSelectedCrosshairStyleIndex(int i) { this.selectedCrosshairStyleIndex = i; }

    public int getSelectedShadowQualityIndex() { return selectedShadowQualityIndex; }
    public int getSelectedLodQualityIndex() { return selectedLodQualityIndex; }
    public void setSelectedLodQualityIndex(int i) { this.selectedLodQualityIndex = i; }
    public void setSelectedShadowQualityIndex(int i) { this.selectedShadowQualityIndex = i; }

    public Button getApplyButton() { return applyButton; }
    public Button getBackButton() { return backButton; }
    public Choice getResolutionButton() { return resolutionButton; }
    public Choice getCrosshairStyleButton() { return crosshairStyleButton; }
    public Slider getVolumeSlider() { return volumeSlider; }
    public Slider getMusicVolumeSlider() { return musicVolumeSlider; }
    public Slider getCrosshairSizeSlider() { return crosshairSizeSlider; }
    public Choice getAntiAliasingButton() { return antiAliasingButton; }
    public Choice getCloudsButton() { return cloudsButton; }
    public Choice getToneMappingButton() { return toneMappingButton; }
    public Choice getShadowQualityButton() { return shadowQualityButton; }
    public Choice getLodQualityButton() { return lodQualityButton; }
    public Slider getShadowDistanceSlider() { return shadowDistanceSlider; }
    public Slider getMaxLightSourcesSlider() { return maxLightSourcesSlider; }
    public Slider getParticleDensitySlider() { return particleDensitySlider; }
    public Slider getRenderDistanceSlider() { return renderDistanceSlider; }
    public Slider getVerticalRenderDistanceSlider() { return verticalRenderDistanceSlider; }
    public Slider getLodDistanceSlider() { return lodDistanceSlider; }
    public Slider getMaxFpsSlider() { return maxFpsSlider; }
    public Slider getUiScaleSlider() { return uiScaleSlider; }
    public Button getKeepUiScaleButton() { return keepUiScaleButton; }
    public Button getRevertUiScaleButton() { return revertUiScaleButton; }
    public List<TaggedButton<CategoryState>> getCategoryButtons() { return categoryButtons; }

}
