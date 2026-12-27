package com.stonebreak.ui.fidelity;

import com.openmason.engine.ui.fidelity.FidelityCase;
import com.openmason.engine.ui.fidelity.FrozenCaptures;
import com.openmason.engine.ui.fidelity.GeometryRule;
import com.openmason.engine.ui.fidelity.MigrationGate;
import com.openmason.engine.ui.fidelity.PixelTolerance;
import com.openmason.engine.ui.runtime.UiRect;
import com.openmason.engine.ui.paint.MasonPaint;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.ui.runtime.GameUiDocuments;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The pause menu migration gate (#297): the shipped {@code screens/pause.omui}, authored in
 * Open Mason, against the legacy renderer's frozen captures, with the strictest rules the ledger
 * sets for pause (geometry {@code FLOAT_EXACT}, pixels {@code EXACT}, the same hit regions and the
 * same action per button). Plus what the gate's static cases cannot show: the Resync slot reflowing
 * when the session changes, and a failing action leaving the menu usable.
 */
@Tag("regression")
class PauseDocumentGateTest {

    /** Every frozen pause capture. */
    static List<FidelityCase> cases() {
        List<FidelityCase> out = new ArrayList<>(FidelityCase.matrix("pause", List.of("field-offline", "field-online"),
            FidelityCase.STANDARD));
        FidelityCase.Viewport hd = FidelityCase.STANDARD.get(0);
        out.add(new FidelityCase("pause", "battle-offline", hd));
        out.add(new FidelityCase("pause", "field-offline-hover-quit", hd));
        out.add(new FidelityCase("pause", "field-offline-hover-resume", hd)); // #297: Resume hovers like the rest
        out.add(new FidelityCase("pause", "field-online-hover-resync", FidelityCase.STANDARD.get(3)));
        return out;
    }

    private static void requireLua() {
        if (!MasonPaint.isAvailable()) {
            assumeTrue(Boolean.getBoolean("ui.script.allowMissingNative"), "the native UI library is not built");
            throw new AssertionError("the native UI library is not built (the Open Mason engine-core jar has no Cenda library for this platform: scripts/openmason-local.sh): "
                + com.openmason.engine.ui.script.UiNativeHealth.check().problems());
        }
    }

    @Test
    void theShippedPauseDocumentPassesTheMigrationGate() throws Exception {
        requireLua();
        MigrationGate.Report r = new MigrationGate(GeometryRule.FLOAT_EXACT, c -> PixelTolerance.EXACT)
            .run("pause", cases(), FrozenCaptures.forTests("pause").replay(), DocumentPauseCapture.shipped());
        assertTrue(r.passed(), r.table());
    }

    @Test
    void goingOnlineReflowsTheResyncSlotAndItsHitRegion() throws Exception {
        requireLua();
        FidelityCase.Viewport vp = FidelityCase.STANDARD.get(3); // 1921x1081 @1.25: half-pixel centres
        try (DocumentPauseCapture.Stage stage = new DocumentPauseCapture.Stage(GameUiDocuments.readScreen("pause"),
                vp.width(), vp.height(), vp.uiScale(), false)) {
            assertTrue(stage.button("resync").isCollapsed(), "offline: five buttons");
            UiRect quitOffline = stage.button("quit").rect();

            stage.host.sessionChanged(MultiplayerSession.Mode.JOIN);
            stage.settle();

            assertFalse(stage.button("resync").isCollapsed(), "online: Resync World appears");
            Map<String, float[]> legacy = FrozenCaptures.forTests("pause").replay()
                .render(new FidelityCase("pause", "field-online", vp)).rects();
            for (String b : DocumentPauseCapture.BUTTONS) {
                UiRect r = stage.button(b).rect();
                float[] want = legacy.get(b);
                assertEquals(want[0], r.x(), 1e-3, b + " x");
                assertEquals(want[1], r.y(), 1e-3, b + " y");
                assertEquals(want[2], r.width(), 1e-3, b + " w");
                assertEquals(want[3], r.height(), 1e-3, b + " h");
                float cx = r.x() + r.width() / 2f;
                assertTrue(hits(stage, "#" + b, cx, r.y() + 0.5f) && hits(stage, "#" + b, cx, r.bottom() - 0.5f),
                    b + " hit region follows its new rect");
            }
            assertEquals(29f * vp.uiScale(), stage.button("quit").rect().y() - quitOffline.y(), 1e-3,
                "the centred panel grows by one slot (46 + 12): every button below the reflow moves half of it");
        }
    }

    @Test
    void aFailingResyncLeavesEveryOtherButtonWorking() throws Exception {
        requireLua();
        try (DocumentPauseCapture.Stage stage = new DocumentPauseCapture.Stage(GameUiDocuments.readScreen("pause"),
                1920, 1080, 1f, true)) {
            stage.services.failResync = true;
            click(stage, "resync");
            click(stage, "resync");
            click(stage, "resume");
            assertEquals(java.util.List.of("stonebreak:network.resync", "stonebreak:network.resync",
                "stonebreak:screen.pause.resume"), stage.services.calls,
                "a failed action is reported to the script, not fatal; the next click still works");
        }
    }

    private static boolean hits(DocumentPauseCapture.Stage stage, String selector, float x, float y) {
        var target = stage.view.instance().q(selector);
        for (var e = stage.view.instance().hitTest(x, y); e != null; e = e.parent()) {
            if (e == target) {
                return true;
            }
        }
        return false;
    }

    private static void click(DocumentPauseCapture.Stage stage, String name) {
        UiRect r = stage.button(name).rect();
        float cx = r.x() + r.width() / 2f;
        float cy = r.y() + r.height() / 2f;
        stage.view.pointerMove(cx, cy);
        stage.view.pointerDown(cx, cy);
        stage.view.pointerUp(cx, cy);
        stage.settle();
    }

    @Test
    void theKeyboardActivatesTheButtons() throws Exception {
        requireLua();
        try (DocumentStage stage = new DocumentStage(GameUiDocuments.readScreen("pause"), 1920, 1080, 1f)) {
            stage.key(com.openmason.engine.ui.masonry.MKeys.KEY_TAB);
            assertEquals(java.util.List.of("stonebreak:screen.pause.resume"),
                stage.key(com.openmason.engine.ui.masonry.MKeys.KEY_ENTER), "Tab focuses Resume, Enter presses it (#299)");
        }
    }

    /**
     * Opt-in ({@code -Dstonebreak.ui.pause.refreeze=true}): re-records every baseline and the geometry from the shipped
     * document. Only for a reviewed, intended change of the menu's look (#459: the Appearance button).
     */
    @Test
    void refreezeTheBaselines() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(Boolean.getBoolean("stonebreak.ui.pause.refreeze"), "opt-in re-freeze");
        requireLua();
        FrozenCaptures.forTests("pause").record(cases(), DocumentPauseCapture.shipped());
    }
}
