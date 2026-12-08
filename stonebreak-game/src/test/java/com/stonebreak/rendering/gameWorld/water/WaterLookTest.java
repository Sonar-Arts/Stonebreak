package com.stonebreak.rendering.gameWorld.water;

import com.openmason.engine.rendering.CendaRender;
import com.openmason.engine.rendering.water.UnderwaterSettings;
import com.openmason.engine.rendering.water.WaterSettings;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The game's water values against what the engine's passes and the voxel water meshes need of them (the optics
 * themselves are tested in OpenMason).
 */
class WaterLookTest {

    @BeforeEach
    void needNative() {
        assumeTrue(CendaRender.isAvailable(), () -> "Cenda render unavailable: " + CendaRender.unavailableReason());
    }

    @Test
    void theWavesFitTheVoxelSurface() {
        WaterSettings s = WaterLook.settings();
        float total = 0f;
        for (WaterSettings.Wave w : s.waves) {
            total += Math.abs(w.amplitude());
            assertEquals(1f, Math.hypot(w.dirX(), w.dirZ()), 2e-3, "unit direction");
        }
        // The vertex stage clamps a cell's surface to +-0.18 blocks around its sewn height: waves that
        // exceed it would flatten against the clamp.
        assertTrue(total <= 0.18f, "wave amplitudes sum to " + total);
        assertTrue(s.patternPeriod % 32 == 0, "the pattern period is whole cubes");
    }

    @Test
    void shallowWaterIsClearAndDeepWaterIsBlue() {
        WaterSettings s = WaterLook.settings();
        // Half the bed's green and blue still arrive through six blocks; red is the first to go.
        assertTrue(Math.exp(-s.absorption[1] * 6) > 0.5 && Math.exp(-s.absorption[2] * 6) > 0.5);
        assertTrue(s.absorption[0] > s.absorption[1] && s.absorption[1] > s.absorption[2]);
        // The body colour works in gradually: under a third at three blocks, most of it by twenty.
        assertTrue(1 - Math.exp(-s.scatterDensity * 3) < 0.33);
        assertTrue(1 - Math.exp(-s.scatterDensity * 20) > 0.85);
        assertTrue(s.scatterColor[2] > s.scatterColor[1] && s.scatterColor[1] > s.scatterColor[0]);
    }

    @Test
    void theUnderwaterLookIsOneTheEngineAccepts() {
        UnderwaterSettings s = WaterLook.underwater();
        // cx_underwater_fog validates the struct: a refused look throws here instead of at the first dive.
        float[] near = CendaRender.underwaterFog(s, 4f, 0f, 2f);
        float[] far = CendaRender.underwaterFog(s, 4f, 0f, 60f);
        assertTrue(near[2] > 0.9f, "two blocks of water barely show: " + near[2]);
        assertTrue(far[0] < 0.01f && far[2] > 0.1f, "at sixty blocks red is gone and blue still carries");
        assertTrue(far[5] > near[5]);
    }
}
