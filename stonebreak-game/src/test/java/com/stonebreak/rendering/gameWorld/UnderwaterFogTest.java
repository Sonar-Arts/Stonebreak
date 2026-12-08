package com.stonebreak.rendering.gameWorld;

import com.stonebreak.world.operations.WorldConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The underwater depth datum: the surface of the water the camera is in, not a constant. (The fog itself is the
 * engine's underwater pass; its model is covered by OpenMason's {@code UnderwaterSettingsTest}.)
 */
class UnderwaterFogTest {

    private static final float SEA = WorldConfiguration.SEA_LEVEL;

    @AfterEach
    void reset() {
        UnderwaterFog.resetSurface();
    }

    @Test
    void depthIsMeasuredFromSeaLevelUntilASurfaceIsSet() {
        assertEquals(SEA, UnderwaterFog.surface());
        assertEquals(0f, UnderwaterFog.depth(SEA + 5));
        assertEquals(12f, UnderwaterFog.depth(SEA - 12));
    }

    @Test
    void aMountainLakeDarkensWithItsOwnDepth() {
        UnderwaterFog.setSurface(180.875f);
        assertEquals(10.875f, UnderwaterFog.depth(170f), 1e-4f);
        assertEquals(0f, UnderwaterFog.depth(181f));
        UnderwaterFog.resetSurface();
        assertEquals(0f, UnderwaterFog.depth(170f), "back at sea level, 170 is far above the sea");
    }

    @Test
    void theShadersAddNoUnderwaterFogOfTheirOwn() {
        assertEquals(0f, UnderwaterFog.SHADER_FOG_DENSITY);
    }
}
