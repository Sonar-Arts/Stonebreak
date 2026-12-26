package com.stonebreak.rendering.lighting;

import com.openmason.engine.atmosphere.MasonAtmosphere;
import com.openmason.engine.atmosphere.SkyModel;
import com.openmason.engine.atmosphere.SkyState;
import com.openmason.engine.atmosphere.SkyVeil;
import com.stonebreak.world.celestial.FrozenMoonCycle;
import com.stonebreak.world.celestial.FrozenSkyLight;
import com.stonebreak.world.celestial.FrozenSunsetFog;
import com.stonebreak.world.celestial.FrozenTimeOfDay;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.RecordComponent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Stonebreak's sky on the engine's sky model (OpenMason #125, #186) against the Java it replaced. Fed the SAME sun,
 * moon and phase (the frozen model's), the model and {@link FrozenSkyLight#compute} agree in every field to
 * rounding, through the whole month; and the sky seen through the weather, from any height, is what
 * {@link FrozenSunsetFog} made of it. So the palette, the exposure, the haze and the evening moved into the engine
 * without moving a colour.
 */
class SkyLightCurvesParityTest {

    private static final float EPS = 2e-6f;

    @BeforeAll
    static void requireNative() {
        assumeTrue(MasonAtmosphere.isAvailable(), () -> "Mason atmosphere unavailable: " + MasonAtmosphere.unavailableReason());
    }

    private interface Moment {
        void check(SkyState now, FrozenSkyLight then, String when) throws ReflectiveOperationException;
    }

    /** Every {@code step} ticks of the whole month, both skies from the frozen sun and moon. */
    private static void throughTheMonth(int step, Moment moment) throws ReflectiveOperationException {
        for (long day = 0; day < FrozenMoonCycle.CYCLE_DAYS; day++) {
            for (int tick = 0; tick < FrozenTimeOfDay.TICKS_PER_DAY; tick += step) {
                FrozenTimeOfDay time = new FrozenTimeOfDay(day * FrozenTimeOfDay.TICKS_PER_DAY + tick);
                Vector3f sun = time.getSunDirection(), moon = FrozenMoonCycle.direction(time);
                float phase = FrozenMoonCycle.phase(time);
                moment.check(SkyMoments.at(sun, moon, phase),
                        FrozenSkyLight.compute(sun, moon, phase, time.getAmbientLightLevel()), "day " + day + " tick " + tick);
            }
        }
    }

    private static void assertColor(Vector3f then, Vector3f now, String what) {
        assertEquals(then.x, now.x, EPS, what + ".x");
        assertEquals(then.y, now.y, EPS, what + ".y");
        assertEquals(then.z, now.z, EPS, what + ".z");
    }

    @Test
    void everyFieldMatchesForTheSameSunAndMoon() throws ReflectiveOperationException {
        int[] compared = {0};
        throughTheMonth(29, (now, then, when) -> {
            // The frozen record's fields: each has its namesake in the engine's state.
            for (RecordComponent field : FrozenSkyLight.class.getRecordComponents()) {
                Object b = field.getAccessor().invoke(then);
                Object a = SkyState.class.getMethod(field.getName()).invoke(now);
                String what = field.getName() + ", " + when;
                if (b instanceof Vector3f v) {
                    assertColor(v, (Vector3f) a, what);
                } else if (b instanceof Float f) {
                    // The exposure is a power of two of an eased log: relative, not absolute.
                    assertEquals(f, (Float) a, EPS * Math.max(1f, Math.abs(f)), what);
                } else {
                    assertEquals(b, a, what);
                }
                compared[0]++;
            }
            assertEquals(FrozenSkyLight.paintedSky(then.sunDir()), now.painted(), EPS, "painted, " + when);
            assertEquals(FrozenSunsetFog.aureoleWidth(then), now.aureoleWidth(), EPS, "aureole width, " + when);
            assertColor(FrozenSunsetFog.clearSkyColor(then), now.clearSkyColor(), "clear sky, " + when);
        });
        assertTrue(compared[0] > 150_000, "compared " + compared[0] + " fields");
    }

    @Test
    void theSkyThroughTheWeatherMatches() throws ReflectiveOperationException {
        float[] storms = {0f, 0.35f, 1f}, eyes = {-60f, WorldConfiguration.SEA_LEVEL + 1.6f, 130f, 600f};
        int[] painted = {0};
        throughTheMonth(97, (now, then, when) -> {
            for (float storm : storms) {
                for (float eye : eyes) {
                    float reach = 1_500f;
                    float sea = SkyModel.seaHorizon(eye - WorldConfiguration.SEA_LEVEL, reach);
                    assertEquals(FrozenSunsetFog.seaHorizon(eye, reach), sea, EPS, "sea horizon from " + eye);
                    // WeatherEffects.veil's values, for a storm of our choosing.
                    SkyState air = now.veiled(new SkyVeil(storm, 0.6f * storm, new float[] {0.6f, 0.624f, 0.672f},
                            new float[] {0.3f, 0.55f, 0.15f}, 1f, sea));
                    float clear = 1f - storm;
                    String at = when + " storm " + storm + " eye " + eye;
                    assertColor(FrozenSunsetFog.tintSky(then.skyColor(), storm), air.skyColor(), "sky, " + at);
                    assertColor(FrozenSunsetFog.tintSky(FrozenSunsetFog.clearSkyColor(then), storm), air.clearSkyColor(),
                            "clear sky, " + at);
                    assertColor(FrozenSunsetFog.tintSky(then.clearZenith(), storm), air.clearZenith(), "zenith, " + at);
                    assertColor(FrozenSunsetFog.tintSky(then.clearHorizon(), storm), air.clearHorizon(), "horizon, " + at);
                    assertColor(FrozenSunsetFog.tintSky(then.sunsetColor(), storm), air.sunsetColor(), "gold, " + at);
                    assertColor(FrozenSunsetFog.tintSky(then.earthShadowColor(), storm), air.earthShadowColor(), "shadow, " + at);
                    assertColor(new Vector3f(then.sunGlow()).mul(clear), air.sunGlow(), "afterglow, " + at);
                    assertEquals(then.twilightBand() * clear, air.twilightBand(), EPS, "band, " + at);
                    Vector3f aureole = FrozenSunsetFog.sunAureole(then, clear, sea, new Vector3f());
                    assertColor(aureole, air.aureole(), "aureole, " + at);
                    assertColor(then.keyLight(), air.keyLight(), "key light, " + at);
                    if (aureole.x > 0f) painted[0]++;
                }
            }
        });
        assertTrue(painted[0] > 5_000, "aureoles compared " + painted[0]);
    }

    @Test
    void theGoldsShapeMatches() {
        Vector3f sun = new Vector3f(0.94f, 0.05f, 0.33f).normalize();
        for (float coverage = -0.3f; coverage <= 1.2f; coverage += 0.1f) {
            for (int bearing = 0; bearing < 360; bearing += 15) {
                for (int up = -30; up <= 90; up += 10) {
                    double b = Math.toRadians(bearing), u = Math.toRadians(up);
                    Vector3f dir = new Vector3f((float) (Math.cos(b) * Math.cos(u)), (float) Math.sin(u),
                            (float) (Math.sin(b) * Math.cos(u)));
                    assertEquals(FrozenSkyLight.sunsetWeight(coverage, dir, sun), SkyModel.sunsetWeight(coverage, dir, sun),
                            EPS, "coverage " + coverage + " bearing " + bearing + " up " + up);
                }
            }
        }
    }
}
