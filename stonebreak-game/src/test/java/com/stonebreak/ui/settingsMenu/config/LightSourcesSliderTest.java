package com.stonebreak.ui.settingsMenu.config;

import com.stonebreak.config.Settings;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The Max Light Sources slider's notches cover the setting's range, finely where few lights are drawn. */
class LightSourcesSliderTest {

    @Test
    void theNotchesRunOverTheWholeRange() {
        int last = (int) SettingsConfig.MAX_LIGHT_SOURCES_NOTCH;
        assertEquals(Settings.MIN_LIGHT_SOURCES, SettingsConfig.lightSourcesAt(0));
        assertEquals(1024, SettingsConfig.lightSourcesAt(last));
        for (int notch = 0; notch <= last; notch++) {
            int count = SettingsConfig.lightSourcesAt(notch);
            assertEquals(notch, SettingsConfig.lightSourcesNotch(count));
            if (notch > 0) assertTrue(count > SettingsConfig.lightSourcesAt(notch - 1));
        }
    }

    @Test
    void theDefaultIsANotchAndOddValuesFindOne() {
        assertEquals(80, SettingsConfig.lightSourcesAt(SettingsConfig.lightSourcesNotch(Settings.DEFAULT_LIGHT_SOURCES)));
        assertEquals(96, SettingsConfig.lightSourcesAt(SettingsConfig.lightSourcesNotch(83)));
    }
}
