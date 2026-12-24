package com.stonebreak.ui.masonry;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Render tests of Stonebreak's own Masonry widgets (moved out of the engine with them, #384): the
 * inventory/hotbar slot, over the headless raster rig.
 */
class StoneWidgetsRenderTest {

    private static final int W = 192;
    private static final int H = 112;

    @Test
    void theHotbarSelectionRingIsVisible() {
        RasterUiFixture plain = new RasterUiFixture(W, H);
        RasterUiFixture selected = new RasterUiFixture(W, H);
        new MItemSlot().bounds(32, 24, 40, 40).render(plain.ui);
        new MItemSlot().hotbarSelected(true).bounds(32, 24, 40, 40).render(selected.ui);

        assertTrue(plain.diff(selected, 32, 24, 72, 64) > 30,
                "the gold ring is how the player knows which slot is live");
    }
}
