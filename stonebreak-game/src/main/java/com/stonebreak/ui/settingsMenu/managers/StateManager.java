package com.stonebreak.ui.settingsMenu.managers;

import com.stonebreak.config.Settings;
import com.openmason.engine.ui.masonry.MButton;
import com.openmason.engine.ui.masonry.MCategoryButton;
import com.openmason.engine.ui.masonry.MDropdown;
import com.openmason.engine.ui.masonry.MSlider;
import com.openmason.engine.ui.masonry.MWidget;
import com.stonebreak.ui.settingsMenu.config.CategoryState;
import com.stonebreak.ui.settingsMenu.config.SettingsConfig;

import java.util.ArrayList;
import java.util.List;

/**
 * Holds the MasonryUI widgets and navigation state for the settings menu.
 * Pure state — no rendering, no GL, no NanoVG. Handlers and the UI host read
 * and mutate these fields; the shipped document lays them out.
 */
public final class StateManager {

    private final Settings settings;

    // ─────────────────────────────────────────────── Widgets
    private MButton applyButton;
    private MButton backButton;
    private MDropdown resolutionButton;
    private MDropdown crosshairStyleButton;
    private MSlider volumeSlider;
    private MSlider musicVolumeSlider;
    private MButton musicEnabledButton;
    private MSlider crosshairSizeSlider;
    private MButton playerNameTagsButton;
    private MButton pauseWorldButton;
    private MButton hideArmWithHudButton;
    private MButton liveMenuBackgroundButton;
    private MButton leafTransparencyButton;
    private MButton cosmeticShapesButton;
    private MButton waterShaderButton;
    private MButton cloudsButton;
    private MButton godRaysButton;
    private MButton bloomButton;
    private MButton ambientOcclusionButton;
    private MDropdown antiAliasingButton;
    private MDropdown toneMappingButton;
    private MButton shadowsButton;
    private MDropdown shadowQualityButton;
    private MSlider shadowDistanceSlider;
    private MButton smoothLightingButton;
    private MButton particlesButton;
    private MSlider particleDensitySlider;
    private MSlider renderDistanceSlider;
    private MSlider verticalRenderDistanceSlider;
    private MSlider lodDistanceSlider;
    private MButton lodEnabledButton;
    private MDropdown lodQualityButton;
    private MButton vsyncButton;
    private MSlider maxFpsSlider;
    private MSlider uiScaleSlider;

    // Confirmation popup shown after applying a UI-scale change (Keep / Revert).
    private MButton keepUiScaleButton;
    private MButton revertUiScaleButton;

    private List<MCategoryButton<CategoryState>> categoryButtons;

    // ─────────────────────────────────────────────── Rows

    /** The widget a setting row shows, or null for the virtual Apply/Back rows. */
    public MWidget widget(CategoryState.SettingType type) {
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
            case CLOUDS_ENABLED   -> cloudsButton;
            case GOD_RAYS         -> godRaysButton;
            case BLOOM            -> bloomButton;
            case AMBIENT_OCCLUSION -> ambientOcclusionButton;
            case ANTI_ALIASING    -> antiAliasingButton;
            case TONE_MAPPING     -> toneMappingButton;
            case SHADOWS          -> shadowsButton;
            case SHADOW_QUALITY   -> shadowQualityButton;
            case SHADOW_DISTANCE  -> shadowDistanceSlider;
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

    public static boolean isSlider(CategoryState.SettingType type) {
        return type == CategoryState.SettingType.VOLUME
                || type == CategoryState.SettingType.MUSIC_VOLUME
                || type == CategoryState.SettingType.CROSSHAIR_SIZE
                || type == CategoryState.SettingType.SHADOW_DISTANCE
                || type == CategoryState.SettingType.PARTICLE_DENSITY
                || type == CategoryState.SettingType.RENDER_DISTANCE
                || type == CategoryState.SettingType.VERTICAL_RENDER_DISTANCE
                || type == CategoryState.SettingType.LOD_DISTANCE
                || type == CategoryState.SettingType.MAX_FPS
                || type == CategoryState.SettingType.UI_SCALE;
    }

    /** The open dropdown (at most one is), or null. */
    public MDropdown openDropdown() {
        for (MDropdown d : new MDropdown[]{resolutionButton, crosshairStyleButton,
                shadowQualityButton, lodQualityButton, antiAliasingButton, toneMappingButton}) {
            if (d != null && d.isOpen()) return d;
        }
        return null;
    }

    /** Every slider, for drag routing. */
    public MSlider[] sliders() {
        return new MSlider[]{volumeSlider, musicVolumeSlider, crosshairSizeSlider, shadowDistanceSlider,
                particleDensitySlider,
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
        float cbw = SettingsConfig.getScaledCategoryButtonWidth();
        float cbh = SettingsConfig.getScaledCategoryButtonHeight();
        for (CategoryState category : CategoryState.values()) {
            MCategoryButton<CategoryState> button = new MCategoryButton<>(category, category.getDisplayName());
            button.size(cbw, cbh).scaleText(true);
            categoryButtons.add(button);
        }
    }

    public void initSettingWidgets() {
        float bw  = SettingsConfig.getScaledButtonWidth();
        float bh  = SettingsConfig.getScaledButtonHeight();
        float sw  = SettingsConfig.getScaledSliderWidth();
        float sh  = SettingsConfig.getScaledSliderHeight();
        float dih = SettingsConfig.getScaledDropdownItemHeight();

        applyButton = new MButton("Apply Settings").size(bw, bh);
        backButton = new MButton("Back").size(bw, bh);

        resolutionButton = new MDropdown("Resolution", resolutionNames()).itemHeight(dih);
        resolutionButton.size(bw, bh);
        resolutionButton.setSelectedIndex(selectedResolutionIndex);

        crosshairStyleButton = new MDropdown("Crosshair", SettingsConfig.CROSSHAIR_STYLE_NAMES).itemHeight(dih);
        crosshairStyleButton.size(bw, bh);
        crosshairStyleButton.setSelectedIndex(selectedCrosshairStyleIndex);

        volumeSlider = new MSlider("Master Volume",
                SettingsConfig.MIN_VOLUME, SettingsConfig.MAX_VOLUME, settings.getMasterVolume())
                .trackHeight(sh);
        volumeSlider.size(sw, sh);

        musicVolumeSlider = new MSlider("Music Volume",
                SettingsConfig.MIN_VOLUME, SettingsConfig.MAX_VOLUME, settings.getMusicVolume())
                .trackHeight(sh);
        musicVolumeSlider.size(sw, sh);

        musicEnabledButton = new MButton(musicEnabledLabel()).size(bw, bh);

        crosshairSizeSlider = new MSlider("Crosshair Size",
                SettingsConfig.MIN_CROSSHAIR_SIZE, SettingsConfig.MAX_CROSSHAIR_SIZE, settings.getCrosshairSize())
                .trackHeight(sh);
        crosshairSizeSlider.size(sw, sh);

        playerNameTagsButton = new MButton(playerNameTagsLabel()).size(bw, bh);
        pauseWorldButton = new MButton(pauseWorldLabel()).size(bw, bh);
        hideArmWithHudButton = new MButton(hideArmWithHudLabel()).size(bw, bh);
        liveMenuBackgroundButton = new MButton(liveMenuBackgroundLabel()).size(bw, bh);

        leafTransparencyButton = new MButton(leafTransparencyLabel()).size(bw, bh);
        cosmeticShapesButton = new MButton(cosmeticShapesLabel()).size(bw, bh);
        waterShaderButton = new MButton(waterShaderLabel()).size(bw, bh);
        cloudsButton = new MButton(cloudsLabel()).size(bw, bh);
        godRaysButton = new MButton(godRaysLabel()).size(bw, bh);
        bloomButton = new MButton(bloomLabel()).size(bw, bh);
        ambientOcclusionButton = new MButton(ambientOcclusionLabel()).size(bw, bh);
        antiAliasingButton = new MDropdown("Anti-Aliasing", SettingsConfig.ANTI_ALIASING_NAMES).itemHeight(dih);
        antiAliasingButton.size(bw, bh);
        antiAliasingButton.setSelectedIndex(antiAliasingIndex());
        toneMappingButton = new MDropdown("Tone Mapping", SettingsConfig.TONE_MAPPING_NAMES).itemHeight(dih);
        toneMappingButton.size(bw, bh);
        toneMappingButton.setSelectedIndex(toneMappingIndex());
        shadowsButton = new MButton(shadowsLabel()).size(bw, bh);

        shadowQualityButton = new MDropdown("Shadow Quality", SettingsConfig.SHADOW_QUALITY_NAMES).itemHeight(dih);
        shadowQualityButton.size(bw, bh);
        shadowQualityButton.setSelectedIndex(selectedShadowQualityIndex);

        shadowDistanceSlider = new MSlider(shadowDistanceLabel(),
                SettingsConfig.MIN_SHADOW_DISTANCE, SettingsConfig.MAX_SHADOW_DISTANCE,
                settings.getShadowDistance())
                .trackHeight(sh).showPercent(false);
        shadowDistanceSlider.size(sw, sh);

        smoothLightingButton = new MButton(smoothLightingLabel()).size(bw, bh);

        particlesButton = new MButton(particlesLabel()).size(bw, bh);
        particleDensitySlider = new MSlider(particleDensityLabel(),
                SettingsConfig.MIN_PARTICLE_DENSITY, SettingsConfig.MAX_PARTICLE_DENSITY,
                Math.round(settings.getParticleDensity() * 100f))
                .trackHeight(sh).showPercent(false);
        particleDensitySlider.size(sw, sh);

        renderDistanceSlider = new MSlider(renderDistanceLabel(),
                SettingsConfig.MIN_RENDER_DISTANCE, SettingsConfig.MAX_RENDER_DISTANCE,
                settings.getRenderDistance())
                .trackHeight(sh).showPercent(false);
        renderDistanceSlider.size(sw, sh);

        verticalRenderDistanceSlider = new MSlider(verticalRenderDistanceLabel(),
                SettingsConfig.MIN_VERTICAL_RENDER_DISTANCE, SettingsConfig.MAX_VERTICAL_RENDER_DISTANCE,
                settings.getVerticalRenderDistance())
                .trackHeight(sh).showPercent(false);
        verticalRenderDistanceSlider.size(sw, sh);

        lodDistanceSlider = new MSlider(lodDistanceLabel(),
                SettingsConfig.MIN_LOD_DISTANCE, SettingsConfig.MAX_LOD_DISTANCE,
                settings.getLodDistance())
                .trackHeight(sh).showPercent(false);
        lodDistanceSlider.size(sw, sh);

        lodEnabledButton = new MButton(lodEnabledLabel()).size(bw, bh);

        lodQualityButton = new MDropdown("LOD Quality", SettingsConfig.LOD_QUALITY_NAMES).itemHeight(dih);
        lodQualityButton.size(bw, bh);
        lodQualityButton.setSelectedIndex(selectedLodQualityIndex);
        vsyncButton = new MButton(vsyncLabel()).size(bw, bh);

        maxFpsSlider = new MSlider(maxFpsLabel(),
                SettingsConfig.MIN_MAX_FPS, SettingsConfig.MAX_MAX_FPS,
                settings.getMaxFps())
                .trackHeight(sh).showPercent(false);
        maxFpsSlider.size(sw, sh);

        uiScaleSlider = new MSlider("UI Scale",
                SettingsConfig.MIN_UI_SCALE, SettingsConfig.MAX_UI_SCALE, settings.getUiScale())
                .trackHeight(sh).showPercent(false);
        uiScaleSlider.size(sw, sh);

        keepUiScaleButton   = new MButton("Keep").size(bw, bh);
        revertUiScaleButton = new MButton("Revert").size(bw, bh);

        // Text on every settings widget tracks the UI scale (opt-in; persists across resizeWidgets).
        for (MWidget w : new MWidget[]{
                applyButton, backButton, resolutionButton, crosshairStyleButton,
                volumeSlider, musicVolumeSlider, musicEnabledButton, crosshairSizeSlider, playerNameTagsButton, pauseWorldButton, hideArmWithHudButton, liveMenuBackgroundButton, leafTransparencyButton, cosmeticShapesButton, waterShaderButton,
                cloudsButton, godRaysButton, bloomButton, ambientOcclusionButton, antiAliasingButton, toneMappingButton,
                shadowsButton,
                shadowQualityButton, shadowDistanceSlider,
                smoothLightingButton, particlesButton, particleDensitySlider, renderDistanceSlider, verticalRenderDistanceSlider, lodDistanceSlider,
                lodEnabledButton, lodQualityButton, vsyncButton, maxFpsSlider, uiScaleSlider, keepUiScaleButton, revertUiScaleButton}) {
            w.scaleText(true);
        }
    }

    /**
     * Re-sizes all existing widgets to match the current uiScale.
     * Call this whenever the scale setting changes.
     */
    public void resizeWidgets() {
        float bw  = SettingsConfig.getScaledButtonWidth();
        float bh  = SettingsConfig.getScaledButtonHeight();
        float sw  = SettingsConfig.getScaledSliderWidth();
        float sh  = SettingsConfig.getScaledSliderHeight();
        float dih = SettingsConfig.getScaledDropdownItemHeight();
        float cbw = SettingsConfig.getScaledCategoryButtonWidth();
        float cbh = SettingsConfig.getScaledCategoryButtonHeight();

        applyButton.size(bw, bh);
        backButton.size(bw, bh);
        resolutionButton.size(bw, bh).itemHeight(dih);
        crosshairStyleButton.size(bw, bh).itemHeight(dih);
        volumeSlider.size(sw, sh);
        musicVolumeSlider.size(sw, sh);
        musicEnabledButton.size(bw, bh);
        crosshairSizeSlider.size(sw, sh);
        playerNameTagsButton.size(bw, bh);
        pauseWorldButton.size(bw, bh);
        hideArmWithHudButton.size(bw, bh);
        liveMenuBackgroundButton.size(bw, bh);
        leafTransparencyButton.size(bw, bh);
        cosmeticShapesButton.size(bw, bh);
        waterShaderButton.size(bw, bh);
        cloudsButton.size(bw, bh);
        godRaysButton.size(bw, bh);
        bloomButton.size(bw, bh);
        ambientOcclusionButton.size(bw, bh);
        antiAliasingButton.size(bw, bh).itemHeight(dih);
        toneMappingButton.size(bw, bh).itemHeight(dih);
        shadowsButton.size(bw, bh);
        shadowQualityButton.size(bw, bh).itemHeight(dih);
        shadowDistanceSlider.size(sw, sh);
        smoothLightingButton.size(bw, bh);
        particlesButton.size(bw, bh);
        particleDensitySlider.size(sw, sh);
        renderDistanceSlider.size(sw, sh);
        verticalRenderDistanceSlider.size(sw, sh);
        lodDistanceSlider.size(sw, sh);
        lodEnabledButton.size(bw, bh);
        lodQualityButton.size(bw, bh).itemHeight(dih);
        vsyncButton.size(bw, bh);
        maxFpsSlider.size(sw, sh);
        uiScaleSlider.size(sw, sh);
        keepUiScaleButton.size(bw, bh);
        revertUiScaleButton.size(bw, bh);
        for (MCategoryButton<CategoryState> button : categoryButtons) {
            button.size(cbw, cbh);
        }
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
        cloudsButton.setOnClick(cloudsAction);
        godRaysButton.setOnClick(godRaysAction);
        bloomButton.setOnClick(bloomAction);
        ambientOcclusionButton.setOnClick(ambientOcclusionAction);
        antiAliasingButton.setOnSelectionChanged(antiAliasingAction);
        toneMappingButton.setOnSelectionChanged(toneMappingAction);
        shadowsButton.setOnClick(shadowsAction);
        shadowQualityButton.setOnSelectionChanged(shadowQualityAction);
        shadowDistanceSlider.setOnChange(shadowDistanceAction);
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

        for (MCategoryButton<CategoryState> button : categoryButtons) {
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

    public void updateButtonSelectionStates() {
        for (MCategoryButton<CategoryState> button : categoryButtons) {
            button.setSelected(button.tag() == selectedCategory);
        }
        // Setting buttons are hover-only; no persistent selection on them.
        resolutionButton.setSelected(false);
        crosshairStyleButton.setSelected(false);
        volumeSlider.setSelected(false);
        musicVolumeSlider.setSelected(false);
        musicEnabledButton.setSelected(false);
        crosshairSizeSlider.setSelected(false);
        playerNameTagsButton.setSelected(false);
        pauseWorldButton.setSelected(false);
        hideArmWithHudButton.setSelected(false);
        liveMenuBackgroundButton.setSelected(false);
        applyButton.setSelected(false);
        backButton.setSelected(false);
        leafTransparencyButton.setSelected(false);
        cosmeticShapesButton.setSelected(false);
        waterShaderButton.setSelected(false);
        cloudsButton.setSelected(false);
        godRaysButton.setSelected(false);
        bloomButton.setSelected(false);
        ambientOcclusionButton.setSelected(false);
        antiAliasingButton.setSelected(false);
        toneMappingButton.setSelected(false);
        shadowsButton.setSelected(false);
        shadowQualityButton.setSelected(false);
        shadowDistanceSlider.setSelected(false);
        smoothLightingButton.setSelected(false);
        particlesButton.setSelected(false);
        particleDensitySlider.setSelected(false);
        renderDistanceSlider.setSelected(false);
        verticalRenderDistanceSlider.setSelected(false);
        lodDistanceSlider.setSelected(false);
        lodEnabledButton.setSelected(false);
        lodQualityButton.setSelected(false);
        vsyncButton.setSelected(false);
        maxFpsSlider.setSelected(false);
        uiScaleSlider.setSelected(false);
    }

    public void closeAllDropdowns() {
        if (resolutionButton != null) resolutionButton.close();
        if (crosshairStyleButton != null) crosshairStyleButton.close();
        if (shadowQualityButton != null) shadowQualityButton.close();
        if (lodQualityButton != null) lodQualityButton.close();
        if (antiAliasingButton != null) antiAliasingButton.close();
        if (toneMappingButton != null) toneMappingButton.close();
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
        return "Clouds: " + (settings.getCloudsEnabled() ? "ON" : "OFF");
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

    public MButton getApplyButton() { return applyButton; }
    public MButton getBackButton() { return backButton; }
    public MDropdown getResolutionButton() { return resolutionButton; }
    public MDropdown getCrosshairStyleButton() { return crosshairStyleButton; }
    public MSlider getVolumeSlider() { return volumeSlider; }
    public MSlider getMusicVolumeSlider() { return musicVolumeSlider; }
    public MButton getMusicEnabledButton() { return musicEnabledButton; }
    public MSlider getCrosshairSizeSlider() { return crosshairSizeSlider; }
    public MButton getPlayerNameTagsButton() { return playerNameTagsButton; }
    public MButton getPauseWorldButton() { return pauseWorldButton; }
    public MButton getHideArmWithHudButton() { return hideArmWithHudButton; }
    public MButton getLiveMenuBackgroundButton() { return liveMenuBackgroundButton; }
    public MButton getLeafTransparencyButton() { return leafTransparencyButton; }
    public MButton getCosmeticShapesButton() { return cosmeticShapesButton; }
    public MButton getWaterShaderButton() { return waterShaderButton; }
    public MButton getCloudsButton() { return cloudsButton; }
    public MButton getGodRaysButton() { return godRaysButton; }
    public MButton getBloomButton() { return bloomButton; }
    public MButton getAmbientOcclusionButton() { return ambientOcclusionButton; }
    public MDropdown getAntiAliasingButton() { return antiAliasingButton; }
    public MDropdown getToneMappingButton() { return toneMappingButton; }
    public MButton getShadowsButton() { return shadowsButton; }
    public MDropdown getShadowQualityButton() { return shadowQualityButton; }
    public MDropdown getLodQualityButton() { return lodQualityButton; }
    public MSlider getShadowDistanceSlider() { return shadowDistanceSlider; }
    public MButton getSmoothLightingButton() { return smoothLightingButton; }
    public MButton getParticlesButton() { return particlesButton; }
    public MSlider getParticleDensitySlider() { return particleDensitySlider; }
    public MSlider getRenderDistanceSlider() { return renderDistanceSlider; }
    public MSlider getVerticalRenderDistanceSlider() { return verticalRenderDistanceSlider; }
    public MSlider getLodDistanceSlider() { return lodDistanceSlider; }
    public MButton getLodEnabledButton() { return lodEnabledButton; }
    public MButton getVsyncButton() { return vsyncButton; }
    public MSlider getMaxFpsSlider() { return maxFpsSlider; }
    public MSlider getUiScaleSlider() { return uiScaleSlider; }
    public MButton getKeepUiScaleButton() { return keepUiScaleButton; }
    public MButton getRevertUiScaleButton() { return revertUiScaleButton; }
    public List<MCategoryButton<CategoryState>> getCategoryButtons() { return categoryButtons; }

}
