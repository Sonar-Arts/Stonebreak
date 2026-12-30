package com.stonebreak.ui.settingsMenu;

import com.stonebreak.config.Settings;
import com.openmason.engine.ui.masonry.MButton;
import com.openmason.engine.ui.masonry.MDropdown;
import com.openmason.engine.ui.masonry.MSlider;
import com.openmason.engine.ui.masonry.MWidget;
import com.stonebreak.ui.settingsMenu.config.CategoryState;
import com.stonebreak.ui.settingsMenu.handlers.ActionHandler;
import com.stonebreak.ui.settingsMenu.handlers.InputHandler;
import com.stonebreak.ui.settingsMenu.managers.SettingsManager;
import com.stonebreak.ui.settingsMenu.managers.StateManager;

/**
 * Facade coordinating the settings sheet: the MasonryUI widgets' state, values and rules. The
 * shipped document {@code screens/settings.omui} presents it as an overlay ({@link SettingsOverlay});
 * the document lays itself out and scrolls, so nothing here knows a position.
 */
public final class SettingsMenu {

    private final StateManager stateManager;
    private final SettingsManager settingsManager;
    private final ActionHandler actionHandler;
    private final InputHandler inputHandler;

    public SettingsMenu() {
        Settings settings = Settings.getInstance();

        this.stateManager = new StateManager(settings);
        this.settingsManager = new SettingsManager(settings);
        this.actionHandler = new ActionHandler(stateManager, settingsManager, settings);
        this.inputHandler = new InputHandler(stateManager, settings, actionHandler);

        stateManager.setCallbacks(
                actionHandler::applySettings,
                actionHandler::goBack,
                actionHandler::onResolutionChange,
                actionHandler::onCrosshairStyleChange,
                actionHandler::onVolumeChange,
                actionHandler::onMusicVolumeChange,
                actionHandler::toggleMusic,
                actionHandler::onCrosshairSizeChange,
                actionHandler::togglePlayerNameTags,
                actionHandler::togglePauseWorld,
                actionHandler::toggleHideArmWithHud,
                actionHandler::toggleLiveMenuBackground,
                actionHandler::toggleLeafTransparency,
                actionHandler::toggleCosmeticShapes,
                actionHandler::toggleWaterShader,
                actionHandler::onCloudQualityChange,
                actionHandler::toggleGodRays,
                actionHandler::toggleBloom,
                actionHandler::toggleAmbientOcclusion,
                actionHandler::onAntiAliasingChange,
                actionHandler::onToneMappingChange,
                actionHandler::toggleShadows,
                actionHandler::onShadowQualityChange,
                actionHandler::onShadowDistanceChange,
                actionHandler::onMaxLightSourcesChange,
                actionHandler::toggleSmoothLighting,
                actionHandler::toggleParticles,
                actionHandler::onParticleDensityChange,
                actionHandler::onRenderDistanceChange,
                actionHandler::onVerticalRenderDistanceChange,
                actionHandler::onLodDistanceChange,
                actionHandler::toggleLodEnabled,
                actionHandler::onLodQualityChange,
                actionHandler::toggleVsync,
                actionHandler::onMaxFpsChange,
                actionHandler::onUiScaleChange,
                actionHandler::confirmUiScale,
                actionHandler::revertUiScale
        );
    }

    // ─────────────────────────────────────────────── Public API

    /** What Back (and Escape) does: the overlay closes itself ({@link SettingsOverlay}). */
    public void setCloser(Runnable closer) { actionHandler.setCloser(closer); }

    /** The sheet just opened: nothing left over from last time is open. */
    public void opened() {
        stateManager.closeAllDropdowns();
        release();
        keyboard = false;
    }

    // ─────────────────────────────────────────────── Document API (#299)
    // The shipped document (screens/settings.omui) reaches the menu through these, by the
    // menu's own rules; the menu stays the controller of every widget and value.

    /** Per frame while the document shows: the UI-scale confirmation's timeout, then the labels. */
    public void tick() {
        actionHandler.tickUiScaleConfirmation();
        stateManager.refreshLabels();
    }

    /**
     * A left press on part {@code target} ({@code category<i>}, {@code row<i>}, {@code item<k>} of
     * the open dropdown, {@code apply}, {@code back}, {@code keep}, {@code revert}, or {@code none})
     * with {@code fraction} = where along a slider's track it landed. The precedence: the
     * confirmation is modal, an open dropdown takes the press (an item selects, its header closes
     * it, anything else just closes it), then categories, rows, Apply and Back.
     *
     * @return true when the press did something
     */
    public boolean press(String target, float fraction) {
        keyboard = false;
        if (stateManager.isUiScaleConfirmActive()) {
            if (target.equals("keep")) { stateManager.getKeepUiScaleButton().click(); return true; }
            if (target.equals("revert")) { stateManager.getRevertUiScaleButton().click(); return true; }
            return false;
        }
        CategoryState.SettingType[] settings = stateManager.getSelectedCategory().getSettings();
        MDropdown open = stateManager.openDropdown();
        if (open != null) {
            if (target.startsWith("item")) {
                open.selectItem(Integer.parseInt(target.substring(4)));
            } else if (target.startsWith("row") && stateManager.widget(settings[row(target)]) == open) {
                open.toggle();
                open.click();
            } else {
                open.close();
            }
            return true;
        }
        if (target.startsWith("category")) {
            stateManager.getCategoryButtons().get(Integer.parseInt(target.substring(8))).click();
            return true;
        }
        if (target.startsWith("row")) {
            int i = row(target);
            if (i < 0 || i >= settings.length) return false;
            MWidget w = stateManager.widget(settings[i]);
            if (w instanceof MSlider slider) {
                slider.beginDragAt(fraction);
            } else if (w instanceof MDropdown d) {
                d.toggle();
                d.click();
            } else if (w instanceof MButton b) {
                b.click();
            } else {
                return false;
            }
            stateManager.setSelectedSettingInCategory(i);
            return true;
        }
        if (target.equals("apply")) {
            stateManager.getApplyButton().click();
            stateManager.setSelectedSettingInCategory(settings.length);
            return true;
        }
        if (target.equals("back")) {
            stateManager.getBackButton().click();
            stateManager.setSelectedSettingInCategory(settings.length + 1);
            return true;
        }
        return false;
    }

    private static int row(String target) {
        return Integer.parseInt(target.substring(3));
    }

    /** The pointer moved with the button held: a dragged slider follows ({@code fraction} of its track). */
    public void drag(float fraction) {
        for (MSlider slider : stateManager.sliders()) {
            slider.dragTo(fraction);
        }
    }

    /** True while a slider is being dragged. */
    public boolean dragging() {
        for (MSlider slider : stateManager.sliders()) {
            if (slider.isDragging()) return true;
        }
        return false;
    }

    /** The button went up: drags end. */
    public void release() {
        for (MSlider slider : stateManager.sliders()) {
            slider.stopDragging();
        }
    }

    /** One key press ({@link InputHandler#key}). */
    public void key(int key, boolean shift) {
        keyboard = true;
        inputHandler.key(key, shift);
    }

    /** The keyboard is driving (a key came after the last press): its row shows a focus mark. */
    private boolean keyboard;

    /**
     * The row the keyboard is on (rows, then Apply at the row count and Back after it), or -1 while
     * the pointer drives.
     */
    public int keyboardFocus() {
        return keyboard ? stateManager.getSelectedSettingInCategory() : -1;
    }

    public StateManager getStateManager() { return stateManager; }
}
