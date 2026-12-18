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

        PostFxSettings off = PostLook.settings(defaults, false, false, false);
        assertFalse(off.bloom);
        assertFalse(off.ao);
        assertEquals(PostFxSettings.AA_NONE, off.aa);
        assertEquals(PostFxSettings.TONEMAPPER_ACES, off.tonemapper);
        assertFalse(off.grade);

        PostFxSettings bloom = PostLook.settings(defaults, true, false, false);
        assertTrue(bloom.bloom);
        assertFalse(bloom.ao);
        assertEquals(PostFxSettings.AA_NONE, bloom.aa);

        PostFxSettings all = PostLook.settings(defaults, true, true, true);
        assertTrue(all.bloom && all.ao);
        assertEquals(PostFxSettings.AA_FXAA, all.aa);
        assertTrue(all.aoFadeEnd > all.aoFadeStart);
        assertFalse(defaults.bloom || defaults.ao, "the engine's defaults are not changed");
    }
}
