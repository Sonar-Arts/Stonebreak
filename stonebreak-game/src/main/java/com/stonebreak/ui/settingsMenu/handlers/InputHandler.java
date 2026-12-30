package com.stonebreak.ui.settingsMenu.handlers;

import static com.openmason.engine.input.InputCodes.*;

import com.stonebreak.config.Settings;
import com.openmason.engine.ui.masonry.MDropdown;
import com.openmason.engine.ui.masonry.MSlider;
import com.stonebreak.ui.settingsMenu.config.CategoryState;
import com.stonebreak.ui.settingsMenu.config.SettingsConfig;
import com.stonebreak.ui.settingsMenu.managers.StateManager;

/**
 * Keyboard rules of the settings menu, one key press at a time ({@link #key}): category navigation,
 * per-category setting navigation, Shift-modified value nudges, Enter/Escape actions.
 */
public final class InputHandler {

    private final StateManager stateManager;
    private final Settings settings;
    private final ActionHandler actionHandler;

    public InputHandler(StateManager stateManager, Settings settings, ActionHandler actionHandler) {
        this.stateManager = stateManager;
        this.settings = settings;
        this.actionHandler = actionHandler;
    }

    /**
     * One key press (the document delivers keys as events, so each press and OS repeat is one
     * step): Left/A and Right/D change category (Shift: adjust the selected value), Up/W and
     * Down/S move the row, Enter activates, Escape goes back; while the UI-scale confirmation is
     * up only Enter (keep) and Escape (revert) act.
     */
    public void key(int key, boolean shift) {
        if (stateManager.isUiScaleConfirmActive()) {
            if (key == KEY_ENTER) actionHandler.confirmUiScale();
            else if (key == KEY_ESCAPE) actionHandler.revertUiScale();
            return;
        }
        boolean left = key == KEY_LEFT || key == KEY_A;
        boolean right = key == KEY_RIGHT || key == KEY_D;
        if (left || right) {
            if (shift) {
                adjustSelectedSettingValue(left ? -1 : 1);
            } else if (left) {
                stateManager.navigateToPreviousCategory();
            } else {
                stateManager.navigateToNextCategory();
            }
        } else if (key == KEY_UP || key == KEY_W) {
            stateManager.navigateToPreviousSettingInCategory();
        } else if (key == KEY_DOWN || key == KEY_S) {
            stateManager.navigateToNextSettingInCategory();
        } else if (key == KEY_ENTER) {
            enter();
        } else if (key == KEY_ESCAPE) {
            actionHandler.goBack();
        }
    }

    private void enter() {
        CategoryState.SettingType[] settingsArr = stateManager.getSelectedCategory().getSettings();
        CategoryState.SettingType current;
        if (stateManager.getSelectedSettingInCategory() < settingsArr.length) {
            current = settingsArr[stateManager.getSelectedSettingInCategory()];
        } else {
            int idx = stateManager.getSelectedSettingInCategory() - settingsArr.length;
            current = (idx == 0) ? CategoryState.SettingType.APPLY : CategoryState.SettingType.BACK;
        }
        if (current == CategoryState.SettingType.RESOLUTION && stateManager.getResolutionButton().isOpen()) {
            confirmResolutionSelection();
        } else {
            actionHandler.executeSelectedAction();
        }
    }

    // ─────────────────────────────────────────────── Value adjust

    private void adjustSelectedSettingValue(int direction) {
        CategoryState.SettingType[] s = stateManager.getSelectedCategory().getSettings();
        if (stateManager.getSelectedSettingInCategory() >= s.length) return;
        CategoryState.SettingType current = s[stateManager.getSelectedSettingInCategory()];
        if (current == null) return;
        switch (current) {
            case RESOLUTION -> adjustResolution(direction);
            case VOLUME -> adjustSlider(stateManager.getVolumeSlider(), direction * SettingsConfig.VOLUME_STEP);
            case MUSIC_VOLUME -> adjustSlider(stateManager.getMusicVolumeSlider(), direction * SettingsConfig.VOLUME_STEP);
            case MUSIC_ENABLED -> { if (direction != 0) actionHandler.toggleMusic(); }
            case CROSSHAIR_STYLE -> adjustCrosshairStyle(direction);
            case CROSSHAIR_SIZE -> adjustSlider(stateManager.getCrosshairSizeSlider(), direction * SettingsConfig.CROSSHAIR_SIZE_STEP);
            case PLAYER_NAME_TAGS -> { if (direction != 0) actionHandler.togglePlayerNameTags(); }
            case PAUSE_WORLD -> { if (direction != 0) actionHandler.togglePauseWorld(); }
            case HIDE_ARM_WITH_HUD -> { if (direction != 0) actionHandler.toggleHideArmWithHud(); }
            case LIVE_MENU_BACKGROUND -> { if (direction != 0) actionHandler.toggleLiveMenuBackground(); }
            case LEAF_TRANSPARENCY -> { if (direction != 0) actionHandler.toggleLeafTransparency(); }
            case COSMETIC_SHAPES -> { if (direction != 0) actionHandler.toggleCosmeticShapes(); }
            case WATER_SHADER -> { if (direction != 0) actionHandler.toggleWaterShader(); }
            case CLOUD_QUALITY -> adjustChoice(stateManager.getCloudsButton(),
                SettingsConfig.CLOUD_QUALITY_NAMES.length, direction, actionHandler::applyCloudQuality);
            case GOD_RAYS -> { if (direction != 0) actionHandler.toggleGodRays(); }
            case BLOOM -> { if (direction != 0) actionHandler.toggleBloom(); }
            case AMBIENT_OCCLUSION -> { if (direction != 0) actionHandler.toggleAmbientOcclusion(); }
            case ANTI_ALIASING -> adjustChoice(stateManager.getAntiAliasingButton(),
                SettingsConfig.ANTI_ALIASING_NAMES.length, direction, actionHandler::applyAntiAliasing);
            case TONE_MAPPING -> adjustChoice(stateManager.getToneMappingButton(),
                SettingsConfig.TONE_MAPPING_NAMES.length, direction, actionHandler::applyToneMapping);
            case SHADOWS -> { if (direction != 0) actionHandler.toggleShadows(); }
            case SHADOW_QUALITY -> adjustShadowQuality(direction);
            case SHADOW_DISTANCE -> adjustSlider(stateManager.getShadowDistanceSlider(), direction * SettingsConfig.SHADOW_DISTANCE_STEP);
            case MAX_LIGHT_SOURCES -> adjustSlider(stateManager.getMaxLightSourcesSlider(), direction);
            case SMOOTH_LIGHTING -> { if (direction != 0) actionHandler.toggleSmoothLighting(); }
            case PARTICLES -> { if (direction != 0) actionHandler.toggleParticles(); }
            case PARTICLE_DENSITY -> adjustSlider(stateManager.getParticleDensitySlider(), direction * SettingsConfig.PARTICLE_DENSITY_STEP);
            case RENDER_DISTANCE -> adjustSlider(stateManager.getRenderDistanceSlider(), direction);
            case VERTICAL_RENDER_DISTANCE -> adjustSlider(stateManager.getVerticalRenderDistanceSlider(),
                direction * SettingsConfig.VERTICAL_RENDER_DISTANCE_STEP);
            case LOD_DISTANCE -> adjustSlider(stateManager.getLodDistanceSlider(), direction);
            case LOD_ENABLED -> { if (direction != 0) actionHandler.toggleLodEnabled(); }
            case LOD_QUALITY -> adjustLodQuality(direction);
            case VSYNC -> { if (direction != 0) actionHandler.toggleVsync(); }
            case MAX_FPS -> adjustSlider(stateManager.getMaxFpsSlider(), direction * SettingsConfig.MAX_FPS_STEP);
            default -> {}
        }
    }

    private void adjustResolution(int direction) {
        MDropdown dropdown = stateManager.getResolutionButton();
        if (dropdown.isOpen()) {
            dropdown.adjustSelection(direction);
            stateManager.setSelectedResolutionIndex(dropdown.selectedIndex());
        } else {
            int currentIndex = settings.getCurrentResolutionIndex();
            int max = settings.getAvailableResolutions().length - 1;
            int next = Math.max(0, Math.min(max, currentIndex + direction));
            settings.setResolutionByIndex(next);
            stateManager.setSelectedResolutionIndex(next);
            dropdown.setSelectedIndex(next);
        }
    }

    private void adjustCrosshairStyle(int direction) {
        MDropdown dropdown = stateManager.getCrosshairStyleButton();
        if (dropdown.isOpen()) {
            dropdown.adjustSelection(direction);
            stateManager.setSelectedCrosshairStyleIndex(dropdown.selectedIndex());
        } else {
            int currentIndex = stateManager.getSelectedCrosshairStyleIndex();
            int max = SettingsConfig.CROSSHAIR_STYLES.length - 1;
            int next = Math.max(0, Math.min(max, currentIndex + direction));
            settings.setCrosshairStyle(SettingsConfig.CROSSHAIR_STYLES[next]);
            stateManager.setSelectedCrosshairStyleIndex(next);
            dropdown.setSelectedIndex(next);
        }
    }

    private void adjustShadowQuality(int direction) {
        MDropdown dropdown = stateManager.getShadowQualityButton();
        if (dropdown.isOpen()) {
            dropdown.adjustSelection(direction);
            stateManager.setSelectedShadowQualityIndex(dropdown.selectedIndex());
        } else {
            int currentIndex = stateManager.getSelectedShadowQualityIndex();
            int max = SettingsConfig.SHADOW_QUALITY_VALUES.length - 1;
            int next = Math.max(0, Math.min(max, currentIndex + direction));
            settings.setShadowQuality(SettingsConfig.SHADOW_QUALITY_VALUES[next]);
            stateManager.setSelectedShadowQualityIndex(next);
            dropdown.setSelectedIndex(next);
        }
    }

    /** Left / right on a dropdown row: moves the open list's highlight, else steps the setting itself. */
    private void adjustChoice(MDropdown dropdown, int count, int direction, java.util.function.IntConsumer apply) {
        if (direction == 0) return;
        if (dropdown.isOpen()) {
            dropdown.adjustSelection(direction);
        } else {
            int next = Math.max(0, Math.min(count - 1, dropdown.selectedIndex() + direction));
            apply.accept(next);
            dropdown.setSelectedIndex(next);
        }
    }

    private void adjustLodQuality(int direction) {
        MDropdown dropdown = stateManager.getLodQualityButton();
        if (dropdown.isOpen()) {
            dropdown.adjustSelection(direction);
            stateManager.setSelectedLodQualityIndex(dropdown.selectedIndex());
        } else {
            int max = SettingsConfig.LOD_QUALITY_VALUES.length - 1;
            int next = Math.max(0, Math.min(max, stateManager.getSelectedLodQualityIndex() + direction));
            actionHandler.applyLodQuality(next);
            dropdown.setSelectedIndex(next);
        }
    }

    private void adjustSlider(MSlider slider, float step) { slider.adjustValue(step); }

    private void confirmResolutionSelection() {
        settings.setResolutionByIndex(stateManager.getSelectedResolutionIndex());
        stateManager.getResolutionButton().close();
    }
}
