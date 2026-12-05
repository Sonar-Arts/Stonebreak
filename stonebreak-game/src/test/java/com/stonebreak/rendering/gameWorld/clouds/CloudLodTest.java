package com.stonebreak.rendering.gameWorld.clouds;

import com.stonebreak.world.fastlod.FastLodQuality;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The cloud LOD boundaries follow the LOD quality preset: a finer preset keeps full-detail cloud farther out,
 * C2 always begins past C1, and with the levels off no ray reaches either.
 */
class CloudLodTest {

    @Test
    void boundariesGrowWithThePreset() {
        FastLodQuality[] presets = FastLodQuality.values();
        for (int i = 0; i < presets.length; i++) {
            FastLodQuality q = presets[i];
            assertTrue(CloudLod.start1(q, true) < CloudLod.start2(q, true), q + ": C1 must begin before C2");
            if (i > 0) {
                assertTrue(CloudLod.start1(presets[i - 1], true) < CloudLod.start1(q, true), q + " C1");
                assertTrue(CloudLod.start2(presets[i - 1], true) < CloudLod.start2(q, true), q + " C2");
            }
        }
    }

    @Test
    void mediumMatchesTheDocumentedDistances() {
        assertEquals(256f, CloudLod.start1(FastLodQuality.MEDIUM, true));
        assertEquals(512f, CloudLod.start2(FastLodQuality.MEDIUM, true));
    }

    @Test
    void offPutsBothBoundariesOutOfReach() {
        for (FastLodQuality q : FastLodQuality.values()) {
            assertEquals(CloudLod.NEVER, CloudLod.start1(q, false));
            assertEquals(CloudLod.NEVER, CloudLod.start2(q, false));
        }
    }
}
