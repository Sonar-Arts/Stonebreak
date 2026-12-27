package com.stonebreak.ui.inventoryScreen.core;

import com.stonebreak.items.Inventory.EquipmentSlot;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.stonebreak.ui.inventoryScreen.core.InventoryLayoutCalculator.InventoryLayout;
import com.stonebreak.ui.support.Resolutions;
import com.stonebreak.ui.support.UiLayoutAssert;
import com.stonebreak.ui.support.UiLayoutAssert.Rect;

/**
 * Guards the inventory panel's layout math: every resolution in {@link Resolutions#ALL} must
 * produce a panel with positive extent, non-overlapping sections, and reasonable scale factors.
 *
 * <p>The regression this prevents: a change to the constants or formula that silently shifts the
 * hotbar row into the main inventory area, or moves a trinket slot off its picture —
 * bugs that only show as visual glitches, not exceptions.
 */
class InventoryLayoutCalculatorTest {

    private static int slotSize() {
        return InventoryLayoutCalculator.getSlotSize();
    }

    // ── geometry helpers: extract section rects from an InventoryLayout ──────────

    private Rect mainInventoryRect(InventoryLayout layout) {
        int rows = com.stonebreak.items.Inventory.MAIN_INVENTORY_ROWS;
        int cols = com.stonebreak.items.Inventory.MAIN_INVENTORY_COLS;
        int pad = InventoryLayoutCalculator.getSlotPadding();
        int w = cols * slotSize() + (cols - 1) * pad;
        int h = rows * slotSize() + (rows - 1) * pad;
        return new Rect(layout.inventorySectionStartX, layout.mainInvContentStartY, w, h);
    }

    private Rect hotbarRowRect(InventoryLayout layout) {
        int cols = com.stonebreak.items.Inventory.HOTBAR_SIZE;
        int pad = InventoryLayoutCalculator.getSlotPadding();
        int w = cols * slotSize() + (cols - 1) * pad;
        return new Rect(layout.inventorySectionStartX, layout.hotbarRowY, w, slotSize());
    }

    private Rect panelRect(InventoryLayout layout) {
        return new Rect(layout.panelStartX, layout.panelStartY,
                layout.inventoryPanelWidth, layout.inventoryPanelHeight);
    }

    // ── tests ─────────────────────────────────────────────────────────────────────

    @Test
    void panelHasPositiveExtentAtEveryResolution() {
        for (Resolutions.Size size : Resolutions.ALL) {
            InventoryLayout layout = InventoryLayoutCalculator.calculateLayout(size.width(), size.height());
            UiLayoutAssert.assertPositiveSize(panelRect(layout), size.toString());
        }
    }

    @Test
    void mainInventoryAndHotbarDoNotOverlap() {
        for (Resolutions.Size size : Resolutions.ALL) {
            InventoryLayout layout = InventoryLayoutCalculator.calculateLayout(size.width(), size.height());
            assertTrue(!mainInventoryRect(layout).overlaps(hotbarRowRect(layout)),
                size + ": main inventory section overlaps the hotbar row");
        }
    }

    @Test
    void sectionsAreOrderedTopToBottom() {
        for (Resolutions.Size size : Resolutions.ALL) {
            InventoryLayout layout = InventoryLayoutCalculator.calculateLayout(size.width(), size.height());
            assertTrue(layout.mainInvContentStartY < layout.hotbarRowY,
                size + ": main inventory must start above hotbar");
        }
    }

    @Test
    void containerLayoutHasPositiveExtentAtEveryResolution() {
        for (Resolutions.Size size : Resolutions.ALL) {
            InventoryLayout layout = InventoryLayoutCalculator.calculateContainerLayout(size.width(), size.height());
            UiLayoutAssert.assertPositiveSize(panelRect(layout), size.toString());
        }
    }

    @Test
    void staticConstantsReturnPositiveValues() {
        assertTrue(InventoryLayoutCalculator.getSlotSize() > 0, "slot size must be positive");
        assertTrue(InventoryLayoutCalculator.getSlotPadding() > 0, "slot padding must be positive");
    }

    @Test
    void isScreenSizeAdequateIsTrueAtMinimumAndFalseOnePixelBelow() {
        int minW = InventoryLayoutCalculator.getMinimumRecommendedWidth();
        int minH = InventoryLayoutCalculator.getMinimumRecommendedHeight();

        assertTrue(InventoryLayoutCalculator.isScreenSizeAdequate(minW, minH),
            "exactly at the reported minimums must count as adequate");
        assertFalse(InventoryLayoutCalculator.isScreenSizeAdequate(minW - 1, minH),
            "one pixel below the minimum width must not count as adequate");
        assertFalse(InventoryLayoutCalculator.isScreenSizeAdequate(minW, minH - 1),
            "one pixel below the minimum height must not count as adequate");
    }

    @Test
    void scaleFactorIsUnityWhenAdequateAndNeverCollapsesBelowFloor() {
        int minW = InventoryLayoutCalculator.getMinimumRecommendedWidth();
        int minH = InventoryLayoutCalculator.getMinimumRecommendedHeight();

        assertEquals(1.0f, InventoryLayoutCalculator.calculateScaleFactor(minW, minH), 0.0001f,
            "an adequate screen must return a scale factor of 1.0");

        float tiny = InventoryLayoutCalculator.calculateScaleFactor(64, 64);
        assertTrue(tiny >= 0.7f && tiny <= 1.0f,
            "scale factor must stay within [0.7, 1.0] but was " + tiny);
    }

    @Test
    void theTrinketSlotsSitBesideTheCentreColumnAndHitTestWhereTheyAre() {
        for (Resolutions.Size size : Resolutions.ALL) {
            InventoryLayoutCalculator.InventoryLayout3Col l3 =
                InventoryLayoutCalculator.calculateThreeColumnLayout(size.width(), size.height());
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                int[] o = InventoryLayoutCalculator.equipmentOrigin(slot, l3.center);
                assertEquals(slot == EquipmentSlot.TRINKET_1 || slot == EquipmentSlot.TRINKET_2, o != null, slot + "");
                if (o == null) {
                    continue;
                }
                assertTrue(o[0] + slotSize() < l3.center.panelStartX, size + ": left of the centre column");
                assertEquals(slot, InventoryLayoutCalculator.equipmentSlotAt(
                    o[0] + slotSize() / 2f, o[1] + slotSize() / 2f, l3.center));
            }
        }
    }
}
