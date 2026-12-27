package com.stonebreak.ui.fidelity;

import com.openmason.engine.ui.paint.MasonPaint;
import com.openmason.engine.ui.fidelity.FidelityCase;
import com.openmason.engine.ui.fidelity.FrozenCaptures;
import com.openmason.engine.ui.fidelity.GeometryRule;
import com.openmason.engine.ui.fidelity.MigrationGate;
import com.openmason.engine.ui.fidelity.PixelTolerance;
import com.stonebreak.ui.DeathMenu;
import com.stonebreak.ui.runtime.GameUiDocuments;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The death menu migration gate (#299): the shipped {@code screens/death.omui}, authored in
 * Open Mason, against the legacy renderer's frozen captures at the strictest rules (geometry
 * {@code FLOAT_EXACT}, pixels {@code EXACT}, the same hit region and the same action). Plus what
 * the static cases cannot show: a click beside the button does nothing, and a UI-scale change
 * moves the title's device-pixel shadow with it.
 */
@Tag("regression")
class DeathDocumentGateTest {

    /** Every frozen death capture. */
    static List<FidelityCase> cases() {
        List<FidelityCase> out = new ArrayList<>(FidelityCase.matrix("death", List.of("dead"), FidelityCase.STANDARD));
        out.add(new FidelityCase("death", "dead-hover-respawn", FidelityCase.STANDARD.get(0)));
        out.add(new FidelityCase("death", "dead-hover-respawn", FidelityCase.STANDARD.get(3)));
        return out;
    }

    static void requireLua() {
        if (!MasonPaint.isAvailable()) {
            assumeTrue(Boolean.getBoolean("ui.script.allowMissingNative"), "the native UI library is not built");
            throw new AssertionError("the native UI library is not built (the Open Mason engine-core jar has no Cenda library for this platform: scripts/openmason-local.sh): "
                + com.openmason.engine.ui.script.UiNativeHealth.check().problems());
        }
    }

    @Test
    void theShippedDeathDocumentPassesTheMigrationGate() throws Exception {
        requireLua();
        MigrationGate.Report r = new MigrationGate(GeometryRule.FLOAT_EXACT, c -> PixelTolerance.EXACT)
            .run("death", cases(), FrozenCaptures.forTests("death").replay(), DocumentDeathCapture.shipped());
        GateAssert.passed(r);
    }

    @Test
    void onlyTheButtonRespawns() throws Exception {
        requireLua();
        try (DocumentStage stage = new DocumentStage(GameUiDocuments.readScreen(DeathMenu.DOCUMENT_ID), 1920, 1080, 1f)) {
            assertEquals(List.of(), stage.clickAt(960, 300), "the title");
            assertEquals(List.of(), stage.clickAt(20, 1060), "the scrim");
            assertEquals(List.of("stonebreak:screen.death.respawn"), stage.click("respawn"));
            assertEquals(List.of("stonebreak:screen.death.respawn"), stage.click("respawn"), "every click respawns");
        }
    }

    @Test
    void theTitleShadowStaysFourDevicePixelsOffAtEveryScale() throws Exception {
        requireLua();
        try (DocumentStage stage = new DocumentStage(GameUiDocuments.readScreen(DeathMenu.DOCUMENT_ID), 1920, 1080, 1.5f)) {
            var front = stage.rect("title");
            var shadow = stage.rect("title-shadow");
            assertEquals(4f, shadow.x() - front.x(), 1e-3);
            assertEquals(4f, shadow.y() - front.y(), 1e-3);
        }
    }
}
