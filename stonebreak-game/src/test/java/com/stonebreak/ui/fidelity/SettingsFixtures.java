package com.stonebreak.ui.fidelity;

import com.openmason.engine.ui.data.UiValue;
import com.stonebreak.config.Settings;
import com.stonebreak.ui.controls.Choice;
import com.stonebreak.ui.runtime.contracts.SettingsContract;
import com.stonebreak.ui.settingsMenu.SettingsMenu;
import com.stonebreak.ui.settingsMenu.config.CategoryState;
import com.stonebreak.ui.settingsMenu.managers.StateManager;

/**
 * Pinned settings screens for the #299 fidelity gates. Every value the screen shows is set
 * ({@link #pin}; {@link #restore} puts the shared {@link Settings} back) and the UI-scale countdown
 * reads a pinned clock. A variant is a category ({@code general} ... {@code audio}) with optional
 * {@code -open} (the category's first dropdown open),
 * {@code -confirm} (the UI-scale confirmation up, 1.5x pending) and {@code -hover-<part>}. Not a
 * test class.
 */
public final class SettingsFixtures {

    private SettingsFixtures() {
    }

    public static final long PINNED_MS = 1_000_000L;

    /** Sets every value the screen shows; returns what to {@link #restore}. */
    public static UiValue.Obj pin() {
        Settings s = Settings.getInstance();
        UiValue.Obj before = SettingsContract.read(s);
        s.setResolution(1920, 1080); // not by index: that would remember a custom size and list it
        s.setMasterVolume(0.8f);
        s.setMusicVolume(0.45f);
        s.setMusicEnabled(true);
        s.setCrosshairStyle("SIMPLE_CROSS");
        s.setCrosshairSize(16f);
        s.setPlayerNameTagsEnabled(true);
        s.setLeafTransparency(true);
        s.setWaterShaderEnabled(true);
        s.setCloudQuality("MEDIUM");
        s.setGodRaysEnabled(false);
        s.setBloomEnabled(true);
        s.setShadowsEnabled(true);
        s.setShadowQuality("MEDIUM");
        s.setShadowDistance(96);
        s.setMaxLightSources(80);
        s.setSmoothLightingEnabled(true);
        s.setRenderDistance(10);
        s.setLodEnabled(true);
        s.setLodDistance(24);
        s.setLodQuality("MEDIUM");
        s.setVsyncEnabled(true);
        s.setMaxFps(144);
        s.setVerticalRenderDistance(128);
        s.setCosmeticShapes(false);
        s.setParticlesEnabled(true);
        s.setParticleDensity(1f);
        s.setPauseSingleplayerWorld(true);
        s.setHideArmWithHud(false);
        s.setLiveMenuBackground(true);
        return before;
    }

    public static void restore(UiValue.Obj before) {
        CategoryState.hideRows(java.util.Set.of());
        SettingsContract.write(Settings.getInstance(), before);
    }

    static CategoryState category(String variant) {
        String base = variant.contains("-") ? variant.substring(0, variant.indexOf('-')) : variant;
        return CategoryState.valueOf(base.toUpperCase(java.util.Locale.ROOT));
    }

    /** A menu (values {@link #pin pinned} first) in the variant's state. */
    public static SettingsMenu menu(String variant) {
        SettingsMenu m = new SettingsMenu();
        StateManager st = m.getStateManager();
        st.setClock(() -> PINNED_MS);
        st.setSelectedCategory(category(variant));
        if (variant.contains("-confirm")) {
            st.getUiScaleSlider().setValue(1.5f);
            st.startUiScaleConfirmation(1.0f);
        }
        m.tick();
        return m;
    }

    /** After the sheet opened (opening closes every list): the variant's {@code -open} dropdown. */
    public static void arrange(SettingsMenu m, String variant) {
        if (!variant.contains("-open")) {
            return;
        }
        StateManager st = m.getStateManager();
        for (CategoryState.SettingType t : st.getSelectedCategory().getSettings()) {
            if (st.widget(t) instanceof Choice d) {
                if (!d.isOpen()) {
                    d.toggle();
                }
                return;
            }
        }
    }

    static String hover(String variant) {
        int i = variant.indexOf("-hover-");
        return i < 0 ? "" : variant.substring(i + "-hover-".length());
    }
}
