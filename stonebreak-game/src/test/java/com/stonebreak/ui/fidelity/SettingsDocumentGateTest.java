package com.stonebreak.ui.fidelity;

import com.openmason.engine.ui.fidelity.FidelityCase;
import com.openmason.engine.ui.fidelity.FrozenCaptures;
import com.openmason.engine.ui.fidelity.GeometryRule;
import com.openmason.engine.ui.fidelity.MigrationGate;
import com.openmason.engine.ui.fidelity.PixelTolerance;
import com.openmason.engine.ui.masonry.MKeys;
import com.openmason.engine.ui.runtime.UiRect;
import com.stonebreak.config.Settings;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The settings sheet's gate: the shipped overlay document against its frozen captures at {@code FLOAT_EXACT}
 * geometry and {@code EXACT} pixels, with the same hit regions and presses. The captures are the redesigned
 * sheet's own (re-frozen with the overlay redesign; the legacy screen's are gone with that design). Plus the
 * interactions the pixels cannot show, run against the real menu: a choice opened and chosen from, closed by a
 * press elsewhere, a toggle flipped from its row, a slider dragged, the list scrolled, the keys.
 */
@Tag("regression")
class SettingsDocumentGateTest {

    /**
     * Every frozen settings capture: every category, open dropdowns, the UI-scale
     * confirmation and the hover looks ({@link SettingsFixtures}).
     */
    static List<FidelityCase> cases() {
        List<FidelityCase> out = new ArrayList<>(FidelityCase.matrix("settings", List.of("general", "quality"),
            FidelityCase.STANDARD));
        for (String v : List.of("performance", "advanced", "extras", "audio", "general-open",
                "general-open-hover-item2", "advanced-open", "general-confirm", "general-confirm-hover-keep",
                "general-hover-category2", "general-hover-row0", "general-hover-apply", "general-hover-back",
                "audio-hover-row2")) {
            out.add(new FidelityCase("settings", v, FidelityCase.STANDARD.get(0)));
        }
        return out;
    }

    @Test
    void theSettingsScreenPassesTheMigrationGate() throws Exception {
        DeathDocumentGateTest.requireLua();
        MigrationGate.Report r = new MigrationGate(GeometryRule.FLOAT_EXACT, c -> PixelTolerance.EXACT)
            .run("settings", cases(), FrozenCaptures.forTests("settings").replay(),
                new DocumentSettingsCapture());
        GateAssert.passed(r);
    }

    private static FidelityCase at(String variant) {
        return new FidelityCase("settings", variant, FidelityCase.STANDARD.get(0));
    }

    @Test
    void aDropdownOpensChoosesAndClosesOnAPressElsewhere() throws Exception {
        DeathDocumentGateTest.requireLua();
        try (DocumentSettingsCapture.Stage stage = DocumentSettingsCapture.stage(at("general"))) {
            stage.services.settingsLive.add("press");
            assertEquals(List.of("stonebreak:screen.settings.press row0"), stage.click("row0-select"));
            assertFalse(stage.q("#row0-list").isCollapsed(), "the list shows");
            assertEquals(List.of("stonebreak:screen.settings.press item2"), stage.click("row0-item2"));
            assertEquals(2, Settings.getInstance().getCurrentResolutionIndex());
            assertTrue(stage.q("#row0-list").isCollapsed(), "choosing closes it");

            stage.click("row0-select");
            assertEquals(List.of("stonebreak:screen.settings.press none"), stage.click("title"));
            assertTrue(stage.q("#row0-list").isCollapsed(), "a press elsewhere on the sheet closes it");
        }
    }

    @Test
    void aWindowResizedByHandShowsAsTheCustomChoice() throws Exception {
        DeathDocumentGateTest.requireLua();
        try (DocumentSettingsCapture.Stage stage = DocumentSettingsCapture.stage(at("general"))) {
            stage.services.settingsLive.add("press");
            Settings s = Settings.getInstance();
            s.setResolution(1437, 812); // what the window's size listener does
            stage.services.settingsMenu.tick();
            stage.settle();
            stage.click("row0-select");
            assertEquals("Custom (1437x812)",
                com.openmason.engine.ui.runtime.UiTexts.label(stage.q("#row0-item7-text")));
            assertTrue(stage.q("#row0-item7").classes().contains("current"));

            assertEquals(List.of("stonebreak:screen.settings.press item7"), stage.click("row0-item7"));
            assertEquals("1437x812", s.getCurrentResolutionString());
        }
    }

    @Test
    void aToggleFlipsFromAnywhereOnItsRow() throws Exception {
        DeathDocumentGateTest.requireLua();
        try (DocumentSettingsCapture.Stage stage = DocumentSettingsCapture.stage(at("quality"))) {
            stage.services.settingsLive.add("press");
            assertTrue(Settings.getInstance().getLeafTransparency());
            assertEquals(List.of("stonebreak:screen.settings.press row0"), stage.click("row0-name"));
            assertFalse(Settings.getInstance().getLeafTransparency(), "the row's name flips it too");
            assertTrue(stage.q("#row0-switch .switch").classes().contains("switch"));
        }
    }

    @Test
    void aSliderFollowsTheDrag() throws Exception {
        DeathDocumentGateTest.requireLua();
        try (DocumentSettingsCapture.Stage stage = DocumentSettingsCapture.stage(at("audio"))) {
            stage.services.settingsLive.addAll(List.of("press", "drag", "release"));
            UiRect r = stage.q("#row0-slider .vslider-track").rect();
            float y = r.y() + r.height() / 2f;
            stage.view.pointerMove(r.x() + r.width() * 0.25f, y);
            stage.view.pointerDown(r.x() + r.width() * 0.25f, y);
            stage.settle();
            assertEquals(0.25f, Settings.getInstance().getMasterVolume(), 1e-2f);
            stage.view.pointerMove(r.x() + r.width() * 0.75f, y + 200);
            stage.settle();
            assertEquals(0.75f, Settings.getInstance().getMasterVolume(), 1e-2f, "the drag follows off the track");
            stage.view.pointerUp(r.x() + r.width() * 0.75f, y + 200);
            stage.settle();
            assertFalse(stage.services.settingsMenu.dragging());
            String shown = com.openmason.engine.ui.runtime.UiTexts.label(stage.q("#row0-value"));
            assertTrue(shown.contains("75%"), "the value follows: " + shown);
        }
    }

    @Test
    void theWheelScrollsTheList() throws Exception {
        DeathDocumentGateTest.requireLua();
        // a small window (400 x 300 logical px): the sheet takes the whole width and its eleven rows scroll
        FidelityCase small = new FidelityCase("settings", "quality", new FidelityCase.Viewport(800, 600, 2f));
        try (DocumentSettingsCapture.Stage stage = DocumentSettingsCapture.stage(small)) {
            assertEquals(0f, stage.rect("sheet").x(), 0.01f, "too narrow for a side sheet: it fills the window");
            UiRect v = stage.rect("viewport");
            float before = stage.rect("row0").y();
            stage.view.input().wheel(v.x() + v.width() / 2f, v.y() + v.height() / 2f, 0, -2, 0);
            stage.settle();
            assertTrue(stage.rect("row0").y() < before, "the rows moved up");
            assertTrue(stage.services.calls.isEmpty(), "scrolling is the document's own: no host action");
        }
    }

    @Test
    void backAndAPressBesideTheSheetCloseIt() throws Exception {
        DeathDocumentGateTest.requireLua();
        try (DocumentSettingsCapture.Stage stage = DocumentSettingsCapture.stage(at("general"))) {
            stage.services.settingsLive.add("press");
            assertTrue(stage.services.settingsOverlay().isOpen());
            assertEquals(List.of("stonebreak:screen.settings.press back"), stage.clickAt(40, 40));
            assertFalse(stage.services.settingsOverlay().isOpen(), "a press beside the sheet goes back");
            assertTrue(stage.services.settingsOverlay().isShowing(), "it is still on screen while it slides away");
        }
    }

    @Test
    void keysStepTheMenuLikeThePoll() throws Exception {
        DeathDocumentGateTest.requireLua();
        try (DocumentSettingsCapture.Stage stage = DocumentSettingsCapture.stage(at("general"))) {
            stage.services.settingsLive.add("key");
            var st = stage.services.settingsMenu.getStateManager();
            assertEquals(List.of("stonebreak:screen.settings.key " + MKeys.KEY_RIGHT), stage.key(MKeys.KEY_RIGHT));
            assertEquals("QUALITY", st.getSelectedCategory().name());
            stage.key(MKeys.KEY_LEFT);
            assertEquals("GENERAL", st.getSelectedCategory().name());
            stage.services.settingsLive.clear(); // Escape would close the sheet
            assertEquals(List.of("stonebreak:screen.settings.key " + MKeys.KEY_ESCAPE), stage.key(MKeys.KEY_ESCAPE));
        }
    }

    /**
     * Opt-in ({@code -Dstonebreak.ui.settings.refreeze=<variant>,...}, e.g. {@code advanced,advanced-open}):
     * re-records ONLY the named settings captures (PNG + their geometry.json entry, every frozen size) from the
     * shipped document,
     * leaving every other baseline byte-for-byte alone. For a reviewed, intended change of those screens — a new
     * setting row (the frozen legacy oracle cannot know rows added after #302) — never to make a failure go away.
     */
    @Test
    void refreezeNamedCases() throws Exception {
        String names = System.getProperty("stonebreak.ui.settings.refreeze", "");
        org.junit.jupiter.api.Assumptions.assumeFalse(names.isBlank(), "opt-in re-freeze");
        DeathDocumentGateTest.requireLua();
        FrozenCaptures frozen = FrozenCaptures.forTests("settings");
        java.nio.file.Path geometry = frozen.geometryFile();
        var json = new com.fasterxml.jackson.databind.ObjectMapper()
                .enable(com.fasterxml.jackson.databind.SerializationFeature.INDENT_OUTPUT);
        var root = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(geometry.toFile());
        var all = (com.fasterxml.jackson.databind.node.ObjectNode) root.get("cases");
        DocumentSettingsCapture live = new DocumentSettingsCapture();
        for (String variant : names.split(",")) {
            // Every frozen size of the variant (settings-quality is frozen at all four standard sizes).
            List<FidelityCase> sizes = new java.util.ArrayList<>();
            for (var size : FidelityCase.STANDARD) {
                FidelityCase c = new FidelityCase("settings", variant.strip(), size);
                if (all.has(c.id())) sizes.add(c);
            }
            assertFalse(sizes.isEmpty(), "no frozen case for " + variant);
            for (FidelityCase c : sizes) {
            MigrationGate.Capture cap = live.render(c);
            cap.image().write(geometry.resolveSibling(c.id() + ".png"));
            var node = json.createObjectNode();
            writeRects(node.putObject("rects"), cap.rects());
            writeRects(node.putObject("hits"), cap.hits());
            var actions = node.putObject("actions");
            new TreeMap<>(cap.actions()).forEach(actions::put);
            all.set(c.id(), node);
            }
        }
        json.writeValue(geometry.toFile(), root);
    }

    private static void writeRects(com.fasterxml.jackson.databind.node.ObjectNode into,
                                   java.util.Map<String, float[]> rects) {
        new TreeMap<>(rects).forEach((name, r) -> {
            var a = into.putArray(name);
            for (float v : r) {
                a.add(v);
            }
        });
    }
}
