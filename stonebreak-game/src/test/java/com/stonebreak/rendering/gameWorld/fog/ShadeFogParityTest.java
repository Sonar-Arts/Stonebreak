package com.stonebreak.rendering.gameWorld.fog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.openmason.engine.atmosphere.FogFrame;
import com.openmason.engine.atmosphere.FogMap;
import com.openmason.engine.atmosphere.FogSettings;
import com.openmason.engine.atmosphere.MasonAtmosphere;
import com.stonebreak.world.ShadeNight;
import com.stonebreak.world.TimeOfDay;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The Shade's fog through the engine's ground fog (OpenMason #187) against the game's own march it replaced
 * ({@link FrozenGroundFog}): the same Shade seen from inside, over and beside it looks the same. The old march jittered
 * its steps per pixel, so what it showed is its mean over the jitter. Both thin out toward the map's edge, each in its
 * own way (the old by the grid it happened to have, the new round the eye): compared short of that.
 */
class ShadeFogParityTest {

    private static final int CELLS = ShadeFogMap.CELLS, CELL = ShadeFogMap.CELL;

    /** A wood on rolling ground. */
    private static final ShadeFogMap.Source WOOD = new ShadeFogMap.Source() {
        @Override
        public boolean isShade(int x, int z) {
            return Math.hypot(x - 20, z + 30) < 170 + 25 * Math.sin(x / 30.0);
        }

        @Override
        public int groundHeight(int x, int z) {
            return (int) Math.round(84 + 7 * Math.sin(x / 60.0) * Math.cos(z / 45.0));
        }
    };

    @BeforeAll
    static void requireNative() {
        assumeTrue(MasonAtmosphere.isAvailable(), () -> "Mason atmosphere unavailable: " + MasonAtmosphere.unavailableReason());
    }

    @Test
    void theFogIsAsThickAsItWas() {
        FrozenGroundFog old = new FrozenGroundFog(-CELLS / 2 * CELL, -CELLS / 2 * CELL, WOOD);
        ShadeFogMap.Grid grid = ShadeFogMap.build(-CELLS / 2, -CELLS / 2, WOOD, null);
        FogSettings look = AtmosphereLook.fog();
        try (FogMap map = new FogMap(CELLS, CELL)) {
            map.restart(grid.x(), grid.z(), cells -> {
                for (long z = cells.z(); z < cells.z() + cells.height(); z++) {
                    for (long x = cells.x(); x < cells.x() + cells.width(); x++) {
                        cells.put(grid.coverageOf(x, z), grid.groundOf(x, z));
                    }
                }
            });
            double[][] eyes = {{6, 87, -4}, {-12, 94, 9}, {3, 125, -7}, {-15, 160, 15}};
            for (double[] eye : eyes) {
                FogFrame frame = new FogFrame();
                frame.eyeX = eye[0];
                frame.eyeHeight = (float) eye[1];
                frame.eyeZ = eye[2];
                frame.groundStrength = 1f;
                double sum = 0, worst = 0;
                int n = 0;
                for (int yaw = 0; yaw < 360; yaw += 12) {
                    for (int pitch = -80; pitch <= 40; pitch += 5) {
                        for (float dist : new float[] {8f, 20f, 45f, 100f, 250f}) {
                            double a = Math.toRadians(yaw), b = Math.toRadians(pitch);
                            double[] dir = {Math.cos(a) * Math.cos(b), Math.sin(b), Math.sin(a) * Math.cos(b)};
                            double before = 0;
                            for (int j = 0; j < 16; j++) before += old.transmittance(eye, dir, dist, (j + 0.5f) / 16f) / 16;
                            float now = MasonAtmosphere.fogGroundEval(look, frame, map, (float) dir[0], (float) dir[1],
                                    (float) dir[2], dist)[0];
                            sum += Math.abs(now - before);
                            worst = Math.max(worst, Math.abs(now - before));
                            n++;
                        }
                    }
                }
                String what = "eye at y " + eye[1] + ": off by " + sum / n + " on average, " + worst + " at worst";
                assertTrue(sum / n < 0.003, what);
                assertTrue(worst < 0.08, what);
            }
        }
    }

    // --- When it is there --------------------------------------------------------------

    private static float strengthAt(int ticks) {
        return ShadeNight.fogStrength(TimeOfDay.directionAt(ticks / 24000f).y);
    }

    @Test
    void noneByDayFullAtMidnight() {
        assertEquals(0f, strengthAt(TimeOfDay.NOON), 1e-6f);
        assertEquals(0f, strengthAt(TimeOfDay.SUNSET), 1e-6f);
        assertEquals(1f, strengthAt(TimeOfDay.MIDNIGHT), 1e-6f);
        assertEquals(0f, strengthAt(TimeOfDay.SUNRISE), 1e-6f);
    }

    @Test
    void formsSteadilyAsTheSunGoesDown() {
        float previous = 0f;
        boolean partial = false;
        // The sun sinks slowly through twilight (TimeOfDay.TWILIGHT_DILATION): -8.6 degrees,
        // where the fog is full, comes about two real minutes after sunset.
        for (int t = TimeOfDay.SUNSET; t <= TimeOfDay.DUSK + 2000; t += 25) {
            float s = strengthAt(t);
            assertTrue(s >= previous - 1e-6f, "fog thinned at tick " + t);
            partial |= s > 0f && s < 1f;
            previous = s;
        }
        assertEquals(1f, previous, 1e-6f);
        assertTrue(partial, "the fog should fade in, not switch on");
    }
}
