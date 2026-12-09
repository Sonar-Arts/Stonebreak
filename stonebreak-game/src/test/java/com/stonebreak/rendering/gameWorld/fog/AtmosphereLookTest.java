package com.stonebreak.rendering.gameWorld.fog;

import com.openmason.engine.atmosphere.FogFrame;
import com.openmason.engine.atmosphere.FogSettings;
import com.openmason.engine.atmosphere.MasonAtmosphere;
import com.stonebreak.world.operations.WorldConfiguration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Stonebreak's air ({@link AtmosphereLook}) through the engine's fog model, without a GL context: the values are
 * ones the engine accepts, and they do what the look promises. The near field is untouched, a ridge a kilometre
 * off is hazed but far from gone, the haze thins with height, a cave has none, the far land never quite becomes
 * sky before the LOD ring dissolves it, and rain thins the haze it replaces.
 */
class AtmosphereLookTest {

    @BeforeAll
    static void requireNative() {
        assumeTrue(MasonAtmosphere.isAvailable(), () -> "Mason atmosphere unavailable: " + MasonAtmosphere.unavailableReason());
    }

    /** A clear day seen from {@code height} above the sea. */
    private static FogFrame frame(float height) {
        FogFrame f = new FogFrame();
        f.eyeHeight = WorldConfiguration.SEA_LEVEL + height;
        f.hazeScale = AtmosphereLook.hazeScale(null, 0f);
        f.color[0] = 0.6f;
        f.color[1] = 0.86f;
        f.color[2] = 0.95f;
        return f;
    }

    private static float opacity(FogFrame frame, float x, float y) {
        return 1f - MasonAtmosphere.fogEval(AtmosphereLook.fog(), frame, x, y, 0f)[0];
    }

    @Test
    void theEngineAcceptsTheLook() {
        FogSettings look = AtmosphereLook.fog();
        // fogBlock refuses any value outside the model's ranges.
        assertEquals(MasonAtmosphere.FOG_BLOCK_FLOATS, MasonAtmosphere.fogBlock(look, frame(16f)).length);
        assertEquals(WorldConfiguration.SEA_LEVEL, look.layers[0].baseHeight);
        assertEquals(AtmosphereLook.START, look.startDistance);
        assertTrue(AtmosphereLook.HAZE, "the haze is on unless -Dstonebreak.fog.haze=off");
    }

    @Test
    void theNearFieldIsUntouched() {
        FogFrame f = frame(16f);
        assertEquals(0f, opacity(f, AtmosphereLook.START - 1f, 0f));
        assertEquals(0f, opacity(f, 20f, -10f));
        // ... and just past the start it is still next to nothing.
        assertTrue(opacity(f, 96f, 0f) < 0.03f);
    }

    @Test
    void distanceReadsAsDistance() {
        FogFrame f = frame(16f);
        float km = opacity(f, 1000f, 0f), twoKm = opacity(f, 2000f, 0f), fourKm = opacity(f, 4000f, 0f);
        assertTrue(km > 0.18f && km < 0.45f, "a kilometre off, hazed but far from gone: " + km);
        assertTrue(twoKm > km && fourKm > twoKm);
        assertTrue(fourKm < AtmosphereLook.MAX_OPACITY + 1e-6f, "never quite sky: " + fourKm);
        assertTrue(opacity(f, 60_000f, 0f) <= AtmosphereLook.MAX_OPACITY * (2f - AtmosphereLook.MAX_OPACITY) + 1e-5f);
        // A peak 300 blocks up at the same distance stands clearer than the valley under it.
        assertTrue(opacity(f, 1000f, 300f) < 0.7f * km);
    }

    @Test
    void theHazeThinsWithHeightAndCavesAreClear() {
        float valley = opacity(frame(4f), 1500f, 0f);
        float ridge = opacity(frame(180f), 1500f, 0f);
        float summit = opacity(frame(500f), 1500f, 0f);
        assertTrue(ridge < 0.5f * valley, "valley " + valley + ", ridge " + ridge);
        assertTrue(summit < ridge);
        // Forty blocks under the sea's level the air is clear, however long the gallery.
        assertTrue(opacity(frame(-40f), 400f, 0f) < 0.005f);
        assertTrue(opacity(frame(-200f), 400f, 0f) < 1e-6f);
    }

    @Test
    void rainThinsTheHazeItReplaces() {
        assertEquals(1f, AtmosphereLook.hazeScale(null, 0f));
        assertEquals(AtmosphereLook.STORM_HAZE, AtmosphereLook.hazeScale(null, 1f), 1e-6f);
        assertTrue(AtmosphereLook.hazeScale(null, 0.5f) < 1f);
        assertEquals(AtmosphereLook.STORM_HAZE, AtmosphereLook.hazeScale(null, 7f), 1e-6f);
    }
}
