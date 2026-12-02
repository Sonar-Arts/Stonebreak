package com.stonebreak.world.spawn;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The spawn search starts near the origin and walks outward: Standard shape 3 has no land guaranteed at the origin
 * (no home continent), so an ocean origin must still find a continent.
 */
class SpawnLocatorSearchRadiusTest {

    @Test
    void theFirstCandidatesStayNearTheOrigin() {
        for (int i = 0; i < 64; i++) {
            assertEquals(1000, SpawnLocator.searchRadius(i, 1000), "candidate " + i);
        }
    }

    @Test
    void laterCandidatesDoubleTheAreaUpToTheCap() {
        assertEquals(2000, SpawnLocator.searchRadius(64, 1000));
        assertEquals(2000, SpawnLocator.searchRadius(95, 1000));
        assertEquals(4000, SpawnLocator.searchRadius(96, 1000));
        int last = 0;
        for (int i = 0; i < 2000; i++) {
            int r = SpawnLocator.searchRadius(i, 1000);
            assertTrue(r >= last, "never shrinks: candidate " + i);
            assertTrue(r <= 256_000, "capped: candidate " + i);
            last = r;
        }
        assertEquals(256_000, last, "reaches basin scale");
    }
}
