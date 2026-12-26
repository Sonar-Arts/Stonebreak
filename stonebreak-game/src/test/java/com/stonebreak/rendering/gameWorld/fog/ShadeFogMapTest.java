package com.stonebreak.rendering.gameWorld.fog;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The fog map marks where the Shade is, softly, carries the ground under it, and follows the camera strip by strip. */
class ShadeFogMapTest {

    private static final int CELLS = ShadeFogMap.CELLS, CELL = ShadeFogMap.CELL;
    private static final int RADIUS = 100;

    /** Two Shade woods, one round the world origin, on ground sloping with x; counts what it is asked. */
    static final class Woods implements ShadeFogMap.Source {
        int shadeAsked, groundAsked;

        @Override
        public boolean isShade(int x, int z) {
            shadeAsked++;
            return x * x + z * z < RADIUS * RADIUS || (x - 420) * (x - 420) + (z + 300) * (z + 300) < 150 * 150;
        }

        @Override
        public int groundHeight(int x, int z) {
            groundAsked++;
            return 70 + Math.floorDiv(x, 16) + Math.floorMod(z, 7);
        }
    }

    private static ShadeFogMap.Grid at(int x, int z, ShadeFogMap.Source source, ShadeFogMap.Grid from) {
        return ShadeFogMap.build(x, z, source, from);
    }

    private static float coverage(ShadeFogMap.Grid g, int worldX, int worldZ) {
        return g.coverageOf(Math.floorDiv(worldX, CELL), Math.floorDiv(worldZ, CELL));
    }

    @Test
    void coverageIsFullInsideTheShadeAndNoneFarFromIt() {
        ShadeFogMap.Grid g = at(-CELLS / 2, -CELLS / 2, new Woods(), null);
        assertEquals(1f, coverage(g, 0, 0));
        assertEquals(1f, coverage(g, 40, -40));
        assertEquals(0f, coverage(g, 0, 300));
        assertEquals(0f, coverage(g, -400, 400));
        // The edge is soft: somewhere across the rim coverage is strictly between.
        boolean partial = false;
        for (int x = RADIUS - 24; x <= RADIUS + 24; x += CELL) {
            float c = coverage(g, x, 0);
            partial |= c > 0f && c < 1f;
        }
        assertTrue(partial, "the Shade's edge should blur");
    }

    @Test
    void theGroundIsKnownWhereverFogIsFiltered() {
        ShadeFogMap.Grid g = at(-CELLS / 2, -CELLS / 2, new Woods(), null);
        Woods truth = new Woods();
        for (int z = g.z() + 1; z < g.z() + CELLS - 1; z++) {
            for (int x = g.x() + 1; x < g.x() + CELLS - 1; x++) {
                if (g.coverageOf(x, z) == 0f) continue;
                for (int dz = -1; dz <= 1; dz++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        assertEquals(truth.groundHeight((x + dx) * CELL + CELL / 2, (z + dz) * CELL + CELL / 2),
                                g.groundOf(x + dx, z + dz), "beside covered cell " + x + ", " + z);
                    }
                }
            }
        }
    }

    @Test
    void aWindowThatFollowedIsTheOneBuiltThere() {
        ShadeFogMap.Grid g = at(-CELLS / 2, -CELLS / 2, new Woods(), null);
        int[][] steps = {{2, 0}, {0, 3}, {-5, 2}, {40, -30}, {-1, -1}, {200, 0}};
        for (int[] step : steps) {
            int x = g.x() + step[0], z = g.z() + step[1];
            g = at(x, z, new Woods(), g);
            ShadeFogMap.Grid whole = at(x, z, new Woods(), null);
            assertArrayEquals(whole.shade(), g.shade());
            assertArrayEquals(whole.coverage(), g.coverage());
            assertArrayEquals(whole.ground(), g.ground());
        }
    }

    @Test
    void aStepAsksOnlyForItsStrip() {
        ShadeFogMap.Grid g = at(-CELLS / 2, -CELLS / 2, new Woods(), null);
        Woods asked = new Woods();
        at(g.x() + ShadeFogMap.STEP, g.z(), asked, g);
        assertTrue(asked.shadeAsked <= ShadeFogMap.STEP * (CELLS + 6), "asked " + asked.shadeAsked);
        assertTrue(asked.groundAsked < 4 * CELLS, "asked " + asked.groundAsked);
    }

    @Test
    void noShadeAsksForNoGround() {
        ShadeFogMap.Source plains = new ShadeFogMap.Source() {
            @Override public boolean isShade(int x, int z) { return false; }
            @Override public int groundHeight(int x, int z) { throw new AssertionError("heights unread without Shade"); }
        };
        assertEquals(0f, at(0, 0, plains, null).groundOf(5, 5));
    }
}
