package com.stonebreak.ui.debug;

import com.openmason.engine.ui.fidelity.FidelityCase;
import com.openmason.engine.ui.fidelity.FrozenCaptures;
import com.openmason.engine.ui.fidelity.GeometryRule;
import com.openmason.engine.ui.fidelity.MigrationGate;
import com.openmason.engine.ui.fidelity.PixelTolerance;
import com.stonebreak.ui.chat.ChatDocumentGateTest;
import com.stonebreak.ui.fidelity.GateAssert;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * The F3 overlay gate (#301, redone 2026-12-03): {@code screens/debug_overlay.omui} against its frozen
 * captures (panel geometry {@code FLOAT_EXACT}, pixels {@code EXACT}). The captures were re-frozen on purpose
 * for the redesign (dark panels, Roboto / JetBrains Mono document fonts, frame graph, UI-scaled sizes); the
 * legacy {@code MStatPanel} look they replaced is gone.
 */
@Tag("regression")
class DebugOverlayDocumentGateTest {

    /**
     * The hitchy snapshot with a monitored document's card at every standard viewport (the small ones wrap
     * the right column), and the everyday snapshot at 1920x1080.
     */
    static List<FidelityCase> cases() {
        List<FidelityCase> out = new ArrayList<>(FidelityCase.matrix("debug-overlay", List.of("with-budgets"),
            FidelityCase.STANDARD));
        out.add(new FidelityCase("debug-overlay", "cards", FidelityCase.STANDARD.get(0)));
        return out;
    }

    @Test
    void theShippedDebugOverlayPassesTheMigrationGate() throws Exception {
        ChatDocumentGateTest.requireLua();
        MigrationGate.Report r = new MigrationGate(GeometryRule.FLOAT_EXACT, c -> PixelTolerance.EXACT)
            .run("debug-overlay", cases(), FrozenCaptures.forTests("debug-overlay").replay(),
                DocumentDebugOverlayCapture.shipped());
        GateAssert.passed(r);
    }

    /**
     * Opt-in ({@code -Dstonebreak.ui.debug.refreeze=true}): re-records every capture (PNG + geometry.json) from
     * the shipped document. Only for a reviewed, intended change of the overlay's look - never to make a
     * failure go away.
     */
    @Test
    void refreezeTheCaptures() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(Boolean.getBoolean("stonebreak.ui.debug.refreeze"),
            "opt-in re-freeze");
        ChatDocumentGateTest.requireLua();
        FrozenCaptures.forTests("debug-overlay").record(cases(), DocumentDebugOverlayCapture.shipped());
    }
}
