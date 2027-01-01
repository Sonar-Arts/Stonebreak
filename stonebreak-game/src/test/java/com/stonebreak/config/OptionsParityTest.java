package com.stonebreak.config;

import com.stonebreak.frozen.FrozenEasingFunctions;
import com.stonebreak.frozen.FrozenTerrainScaleOption;
import com.stonebreak.ui.crosshair.CrosshairSettings.CrosshairStyle;
import com.stonebreak.util.easing.EasingFunctions;
import com.stonebreak.util.easing.EasingType;
import com.stonebreak.world.fastlod.FastLodQuality;
import com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What libstonebreak declares by name against the Java that knew it before, or still needs the same names (#479). Settings: {@link SettingsParityTest}. */
class OptionsParityTest {

    @Test
    void theChoicesAreTheNamesJavaKnows() {
        Settings settings = Settings.defaults();
        assertEquals(Arrays.stream(CrosshairStyle.values()).map(Enum::name).toList(), settings.store().setting("crosshairStyle").spec().choices());
        assertEquals(Arrays.stream(FastLodQuality.values()).map(Enum::name).toList(), settings.store().setting("lodQuality").spec().choices());
        assertEquals(FastLodQuality.DEFAULT.name(), settings.getLodQuality());
        assertEquals(List.of(Settings.ANTI_ALIASING_MODES), settings.store().setting("antiAliasing").spec().choices());
        assertEquals(List.of(Settings.TONE_MAPPINGS), settings.store().setting("toneMapping").spec().choices());
        assertEquals(Settings.SHADOW_QUALITIES, settings.store().setting("shadowQuality").spec().choices());
    }

    @Test
    void terrainScales() {
        assertEquals(FrozenTerrainScaleOption.DEFAULT, TerrainScaleOption.DEFAULT);
        for (TerrainScalePreset p : new TerrainScalePreset[]{null, TerrainScalePreset.ONE_TO_FOUR, TerrainScalePreset.ONE_TO_TWO, TerrainScalePreset.ONE_TO_ONE}) {
            assertEquals(FrozenTerrainScaleOption.label(p), TerrainScaleOption.label(p));
            assertEquals(FrozenTerrainScaleOption.describe(p), TerrainScaleOption.describe(p));
            assertEquals(FrozenTerrainScaleOption.next(p), TerrainScaleOption.next(p));
        }
        for (String t : new String[]{null, "", " ", "1:4", " 1:2 ", "1", "2", "4", "3", "one_to_one", "ONE_TO_TWO", ":4", "1:", "x"}) {
            assertEquals(FrozenTerrainScaleOption.parse(t), TerrainScaleOption.parse(t), t);
        }
    }

    /** To the last bit, but for the curves of pow and sin: there C++ and Java may round the double before the float differently. */
    @Test
    void easing() {
        int other = 0, all = 0;
        for (EasingType type : EasingType.values()) {
            for (int i = -200; i <= 4300; i++) {
                float t = i / 4096f, was = FrozenEasingFunctions.apply(t, type), is = EasingFunctions.apply(t, type);
                all++;
                if (was == is) continue;
                other++;
                assertTrue(type.name().contains("Expo") || type.name().contains("Elastic"), type + " at " + t + ": " + was + " and " + is);
                assertEquals(was, is, Math.ulp(was) * 2, type + " at " + t);
            }
        }
        assertTrue(other < all / 1000, other + " of " + all + " differ");
    }
}
