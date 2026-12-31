package com.stonebreak.rendering.gameWorld.clouds;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** How the clouds sink toward the horizon ({@link CloudRenderer#curve}). */
class CloudCurveTest {

    private static float sink(double eyeY, float reach, float distance) {
        return CloudRenderer.curve(eyeY, reach) * distance * distance;
    }

    @Test
    void lowCloudSinksItsShareOfTheWayToTheEyesLevel() {
        for (float reach : new float[] {600f, 1152f, 2400f, 5000f}) {
            assertEquals(CloudRenderer.BEND * (190.0 - 90.0), sink(90, reach, 0.85f * reach), 0.01, "reach " + reach);
        }
    }

    @Test
    void nearCloudHardlyMoves() {
        assertTrue(sink(70, 1152f, 100f) < 2f, "a cloud overhead stays where its rain falls from");
    }

    @Test
    void cloudLiesFlatForAnEyeAmongIt() {
        assertEquals(0f, CloudRenderer.curve(190, 1152f));
        assertEquals(0f, CloudRenderer.curve(600, 1152f));
    }

    @Test
    void neverSinksWithoutBound() {
        assertTrue(sink(-400, 1152f, 0.85f * 1152f) <= 130.01f);
        assertTrue(sink(64, 100f, 100f) < 10f, "a tiny view distance does not drag the sky down");
    }
}
