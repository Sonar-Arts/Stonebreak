package com.stonebreak.rendering.pipeline;

import com.openmason.engine.rendering.CendaRender;
import com.openmason.engine.rendering.postfx.PostFxSettings;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The game's post-stack values (OpenMason #127): the switches turn exactly their effect on, and nothing else of
 * the engine's defaults moves (the tone curve stays ACES and ungraded, so the look is unchanged while every switch
 * is off).
 */
class PostLookTest {

    @Test
    void theSwitchesTurnOnOnlyTheirEffect() {
        assumeTrue(CendaRender.isAvailable(), () -> "Cenda render unavailable: " + CendaRender.unavailableReason());
        PostFxSettings defaults = CendaRender.postDefaults();

        PostFxSettings off = PostLook.settings(defaults, false, false, "off", "aces");
        assertFalse(off.bloom);
        assertFalse(off.ao);
        assertEquals(PostFxSettings.AA_NONE, off.aa);
        assertEquals(PostFxSettings.TONEMAPPER_ACES, off.tonemapper);
        assertFalse(off.grade);

        PostFxSettings bloom = PostLook.settings(defaults, true, false, "off", "aces");
        assertTrue(bloom.bloom);
        assertFalse(bloom.ao);
        assertEquals(PostFxSettings.AA_NONE, bloom.aa);

        PostFxSettings all = PostLook.settings(defaults, true, true, "fxaa", "aces");
        assertTrue(all.bloom && all.ao);
        assertEquals(PostFxSettings.AA_FXAA, all.aa);
        assertEquals(PostFxSettings.AA_SMAA, PostLook.settings(defaults, false, false, "smaa", "aces").aa);
        PostFxSettings taa = PostLook.settings(defaults, false, false, "taa", "aces");
        assertEquals(PostFxSettings.AA_TAA, taa.aa);
        assertTrue(taa.taaFeedback > 0.5f && taa.taaNear > 0.15f, "keeps history, skips the first-person slab");
        assertEquals(PostFxSettings.AA_NONE, PostLook.settings(defaults, false, false, "nonsense", "aces").aa);
        PostFxSettings agx = PostLook.settings(defaults, false, false, "off", "agx");
        assertEquals(PostFxSettings.TONEMAPPER_AGX, agx.tonemapper);
        assertFalse(agx.bloom || agx.ao || agx.grade, "the curve alone");
        assertTrue(all.aoFadeEnd > all.aoFadeStart);
        assertFalse(defaults.bloom || defaults.ao, "the engine's defaults are not changed");
    }
}
