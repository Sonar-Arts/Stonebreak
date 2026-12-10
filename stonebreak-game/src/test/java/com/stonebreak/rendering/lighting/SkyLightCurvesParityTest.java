package com.stonebreak.rendering.lighting;

import com.openmason.engine.atmosphere.MasonAtmosphere;
import com.stonebreak.world.celestial.FrozenMoonCycle;
import com.stonebreak.world.celestial.FrozenSkyLight;
import com.stonebreak.world.celestial.FrozenTimeOfDay;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.RecordComponent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The sky's palette on the engine's sky curves (OpenMason #125) against the Java ramps it replaced: fed the SAME
 * sun, moon and phase (the frozen model's), {@link SkyLight#compute} and {@link FrozenSkyLight#compute} agree in
 * every field to rounding, through the whole month. So the night-to-day colour ramps, the moonlit night and the
 * moon's light moved into the engine as data without moving a colour.
 */
class SkyLightCurvesParityTest {

    private static final float EPS = 2e-6f;

    @BeforeAll
    static void requireNative() {
        assumeTrue(MasonAtmosphere.isAvailable(), () -> "Mason atmosphere unavailable: " + MasonAtmosphere.unavailableReason());
    }

    @Test
    void everyFieldMatchesForTheSameSunAndMoon() throws ReflectiveOperationException {
        int compared = 0;
        for (long day = 0; day < FrozenMoonCycle.CYCLE_DAYS; day++) {
            for (int tick = 0; tick < FrozenTimeOfDay.TICKS_PER_DAY; tick += 29) {
                FrozenTimeOfDay time = new FrozenTimeOfDay(day * FrozenTimeOfDay.TICKS_PER_DAY + tick);
                Vector3f sun = time.getSunDirection(), moon = FrozenMoonCycle.direction(time);
                float phase = FrozenMoonCycle.phase(time), ambient = time.getAmbientLightLevel();
                SkyLight now = SkyLight.compute(sun, moon, phase, ambient);
                FrozenSkyLight then = FrozenSkyLight.compute(sun, moon, phase, ambient);
                for (RecordComponent field : SkyLight.class.getRecordComponents()) {
                    Object a = field.getAccessor().invoke(now);
                    Object b = FrozenSkyLight.class.getMethod(field.getName()).invoke(then);
                    String what = field.getName() + ", day " + day + " tick " + tick;
                    if (a instanceof Vector3f v) {
                        Vector3f w = (Vector3f) b;
                        assertEquals(w.x, v.x, EPS, what + ".x");
                        assertEquals(w.y, v.y, EPS, what + ".y");
                        assertEquals(w.z, v.z, EPS, what + ".z");
                    } else if (a instanceof Float f) {
                        // The exposure is a power of two of an eased log: relative, not absolute.
                        assertEquals((Float) b, f, EPS * Math.max(1f, Math.abs(f)), what);
                    } else {
                        assertEquals(b, a, what);
                    }
                    compared++;
                }
            }
        }
        assertTrue(compared > 150_000, "compared " + compared + " fields");
    }
}
