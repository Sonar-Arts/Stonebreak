package com.stonebreak.ui.fidelity;

import com.openmason.engine.ui.paint.MasonPaint;
import com.openmason.engine.ui.fidelity.FidelityCase;
import com.openmason.engine.ui.fidelity.FidelityCase.Viewport;
import com.openmason.engine.ui.fidelity.FrozenCaptures;
import com.openmason.engine.ui.fidelity.GeometryRule;
import com.openmason.engine.ui.fidelity.MigrationGate;
import com.openmason.engine.ui.fidelity.PixelTolerance;
import com.stonebreak.ui.furnace.core.DocumentFurnaceCapture;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The furnace migration gate (#298): the shipped {@code screens/furnace.omui}, authored in Open
 * Mason, against the legacy renderer's frozen captures on every furnace case (unlit and lit across the
 * fidelity viewports, 800x600 at 2x, a hovered inventory slot). The document reproduces the legacy
 * integer layout (truncating centring included) in its code-behind, so the strictest rules hold:
 * geometry {@code FLOAT_EXACT}, pixels {@code EXACT}. Interaction parity is
 * {@code FurnaceDocumentInteractionTest}.
 */
@Tag("regression")
class FurnaceDocumentGateTest {

    /** Every frozen furnace capture: slots empty, the lit crucible on the pinned clock. */
    static List<FidelityCase> cases() {
        List<FidelityCase> out = new ArrayList<>(FidelityCase.matrix("furnace", List.of("unlit", "lit"),
            FidelityCase.STANDARD));
        out.add(new FidelityCase("furnace", "unlit", new Viewport(800, 600, 2f)));
        out.add(new FidelityCase("furnace", "lit-hover-main0", FidelityCase.STANDARD.get(0)));
        return out;
    }

    @Test
    void theShippedFurnaceDocumentPassesTheMigrationGate() throws Exception {
        if (!MasonPaint.isAvailable()) {
            assumeTrue(Boolean.getBoolean("ui.script.allowMissingNative"), "the native UI library is not built");
            throw new AssertionError("the native UI library is not built (the Open Mason engine-core jar has no Cenda library for this platform: scripts/openmason-local.sh): "
                + com.openmason.engine.ui.script.UiNativeHealth.check().problems());
        }
        MigrationGate.Report r = new MigrationGate(GeometryRule.FLOAT_EXACT, c -> PixelTolerance.EXACT)
            .run("furnace", cases(), FrozenCaptures.forTests("furnace").replay(), DocumentFurnaceCapture.shipped());
        assertTrue(r.passed(), r.table());
    }

    /**
     * Opt-in ({@code -Dstonebreak.ui.furnace.refreeze=true}): re-records every baseline and the geometry from the
     * shipped document. Only for a reviewed, intended change of the screen's look (2026-12-06: the
     * bronze-framed container skin).
     */
    @Test
    void refreezeTheBaselines() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(Boolean.getBoolean("stonebreak.ui.furnace.refreeze"),
            "opt-in re-freeze");
        org.junit.jupiter.api.Assumptions.assumeTrue(com.openmason.engine.ui.paint.MasonPaint.isAvailable(),
            "the native UI library is not built");
        FrozenCaptures.forTests("furnace").record(cases(), DocumentFurnaceCapture.shipped());
    }
}
