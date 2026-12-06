package com.stonebreak.ui.characterScreen;

import com.openmason.engine.ui.fidelity.FrozenCaptures;
import com.openmason.engine.ui.fidelity.GeometryRule;
import com.openmason.engine.ui.fidelity.MigrationGate;
import com.openmason.engine.ui.fidelity.PixelTolerance;
import com.stonebreak.ui.chat.ChatDocumentGateTest;
import com.stonebreak.ui.fidelity.GateAssert;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The character sheet migration gate (#301): {@code screens/character_sheet.omui} against the legacy
 * renderer's frozen captures (panel, tab strip, tiles, class rows, buttons and feat rows {@code FLOAT_EXACT},
 * pixels {@code EXACT}; the 3D preview is GL and absent on both raster sides).
 */
@Tag("regression")
class CharacterSheetDocumentGateTest {

    @Test
    void theShippedCharacterSheetPassesTheMigrationGate() throws Exception {
        ChatDocumentGateTest.requireLua();
        MigrationGate.Report r = new MigrationGate(GeometryRule.FLOAT_EXACT, c -> PixelTolerance.EXACT)
            .run("character-sheet", CharacterSheetFixtures.cases(), FrozenCaptures.forTests("character-sheet").replay(),
                DocumentCharacterSheetCapture.shipped());
        GateAssert.passed(r);
    }

    /**
     * Opt-in ({@code -Dstonebreak.ui.sheet.refreeze=true}): re-records every baseline and the geometry from the
     * shipped document. Only for a reviewed, intended change of the screen's look (2026-12-06: the class and
     * ability descriptions were reworded without em-dashes).
     */
    @Test
    void refreezeTheBaselines() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(Boolean.getBoolean("stonebreak.ui.sheet.refreeze"),
            "opt-in re-freeze");
        ChatDocumentGateTest.requireLua();
        FrozenCaptures.forTests("character-sheet").record(CharacterSheetFixtures.cases(),
            DocumentCharacterSheetCapture.shipped());
    }
}
