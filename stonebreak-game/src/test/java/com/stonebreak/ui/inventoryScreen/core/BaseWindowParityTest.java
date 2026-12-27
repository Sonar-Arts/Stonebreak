package com.stonebreak.ui.inventoryScreen.core;

import com.openmason.engine.ui.paint.MasonPaint;
import com.openmason.engine.ui.runtime.UiElement;
import com.openmason.engine.ui.runtime.UiRect;
import com.stonebreak.ui.characterScreen.CharacterScreen;
import com.stonebreak.ui.characterScreen.CharacterSheetFixtures;
import com.stonebreak.ui.characterScreen.DocumentCharacterSheetCapture;
import com.stonebreak.ui.fidelity.DocumentStage;
import com.stonebreak.ui.fidelity.UiRaster;
import com.stonebreak.ui.inventoryScreen.InventoryScreen;
import com.stonebreak.ui.runtime.GameUiDocuments;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The Character tab (the inventory document) and the Talents tab (the character sheet document) share one base
 * window: frame, header, tab strip, the paper-doll column and the stat column. Switching tabs must not move a
 * pixel of it, at any window size or UI scale: every shared element of the sheet document ({@code b-<name>}) has
 * exactly the rect of its inventory twin ({@code <name>}), in device pixels.
 */
@Tag("regression")
class BaseWindowParityTest {

    /** {width, height, scale x 100}: the fidelity viewports plus odd sizes and fractional scales. */
    private static final int[][] VIEWPORTS = {
        {1920, 1080, 100}, {1280, 720, 75}, {1921, 1081, 125}, {3840, 2160, 200}, {1366, 768, 100},
        {1920, 1052, 100}, {3440, 1368, 125}, {3200, 1800, 80}, {2560, 1440, 150}, {1600, 901, 90},
        {1919, 1079, 110}, {2561, 1441, 133},
    };

    private static List<String> shared() {
        List<String> names = new ArrayList<>(List.of("left-col", "doll", "figure", "info", "level-row", "xp-track",
            "hp", "hp-pips", "mp", "sp", "pools", "hdr-status", "status-row",
            "right-col", "stats", "hdr-attr", "hdr-res", "fire", "hdr-off", "attack", "hdr-def", "block",
            "hdr-feats", "feats"));
        for (int i = 0; i < 10; i++) {
            names.add("equip-cell" + i);
            names.add("equip" + i);
            names.add("equip-icon" + i);
        }
        for (int i = 0; i < 6; i++) {
            names.add("status-cell" + i);
            names.add("status" + i);
        }
        for (String a : List.of("str", "dex", "con", "int", "wis", "cha")) {
            names.add(a);
            names.add(a + "-label");
            names.add(a + "-minus");
            names.add(a + "-value");
            names.add(a + "-plus");
        }
        return names;
    }

    @Test
    void theSharedWindowIsPixelIdenticalOnBothTabs() throws Exception {
        assumeTrue(MasonPaint.isAvailable(), "the native UI library is not built");
        List<String> problems = new ArrayList<>();
        for (int[] vp : VIEWPORTS) {
            int w = vp[0];
            int h = vp[1];
            float scale = vp[2] / 100f;
            String at = w + "x" + h + "@" + scale;
            try (DocumentInventoryCapture.Stage inv = new DocumentInventoryCapture.Stage(
                     GameUiDocuments.readScreen(InventoryScreen.DOCUMENT_ID), w, h, scale,
                     InventoryFixtures.player("empty"));
                 UiRaster fonts = new UiRaster(w, h, scale)) {
                CharacterScreen screen = CharacterSheetFixtures.screen(fonts.backend());
                try (DocumentStage sheet = DocumentCharacterSheetCapture.stage(
                         GameUiDocuments.readScreen(CharacterScreen.DOCUMENT_ID), screen, w, h, scale)) {
                    // the anchor both windows hang off: the sheet's panel
                    compare(problems, at, "anchor", inv.q("#sheet"), sheet.q("#panel"));
                    // the frame, the header and the first tab
                    compare(problems, at, "frame", inv.q("#panel"), sheet.q("#frame"));
                    compare(problems, at, "header", inv.q("#plaque"), sheet.q("#b-header"));
                    compare(problems, at, "tab0", inv.q("#tab0"), sheet.view.instance().qAll(".sheet-tab").get(0));
                    compare(problems, at, "tab1", inv.q("#tab1"), sheet.view.instance().qAll(".sheet-tab").get(1));
                    for (String name : shared()) {
                        compare(problems, at, name, inv.q("#" + name), sheet.q("#b-" + name));
                    }
                }
            }
        }
        assertEquals(List.of(), problems, "shared elements that move between the tabs");
    }

    private static void compare(List<String> problems, String at, String name, UiElement a, UiElement b) {
        assertNotNull(a, "inventory element " + name);
        assertNotNull(b, "sheet element " + name);
        UiRect ra = a.rect();
        UiRect rb = b.rect();
        if (ra.x() != rb.x() || ra.y() != rb.y() || ra.width() != rb.width() || ra.height() != rb.height()) {
            problems.add(at + " " + name + ": " + ra + " vs " + rb);
        }
    }
}
