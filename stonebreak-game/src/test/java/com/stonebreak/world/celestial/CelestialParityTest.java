package com.stonebreak.world.celestial;

import com.openmason.engine.atmosphere.MasonAtmosphere;
import com.stonebreak.rendering.lighting.SkyLight;
import com.stonebreak.world.MoonCycle;
import com.stonebreak.world.TimeOfDay;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.RecordComponent;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Stonebreak's day and sky on the ENGINE's celestial model (OpenMason #125) against the Java they replaced:
 * {@link FrozenTimeOfDay}, {@link FrozenMoonCycle} and {@link FrozenSkyLight} are copies of {@code TimeOfDay},
 * {@code MoonCycle} and {@code SkyLight} from before the move (never edited). The clock must agree to the tick
 * (the same float arithmetic, in C++), and the sun and everything the sky derives from it to within what a
 * different {@code sin} rounds to.
 *
 * <p>The moon is the one place the engine is deliberately NOT the old arithmetic: the Java turned the sun about
 * the pole with JOML's float {@code rotateAxis}, whose cosine comes from {@code sqrt(1 - sin²)} and loses up to
 * 2.6e-4 of a unit vector near a half turn (the full moon). The engine's rotation is exact to float precision,
 * so {@link #theMoonKeepsItsMonthAndItsPlace} holds the engine to the exact rotation and the old code to its
 * own error bound, and the light that follows the moon is compared within what that error moves it.
 */
class CelestialParityTest {

    /** A direction's components: one math library's last bit against another's. */
    private static final float DIRECTION = 2e-6f;
    /** The old moon's distance from the exact rotation (JOML's float cosFromSin near a half turn), with margin. */
    private static final float OLD_MOON_ERROR = 4e-4f;
    /** The engine's moon against the exact rotation, computed in double. */
    private static final float MOON_EXACT = 1e-6f;
    /**
     * What {@link #OLD_MOON_ERROR} moves the light that follows the moon while it rises or sets: the moonlight
     * ramp has slope 6 over the moon's height, and the night exposure about 3 over the moonlight.
     */
    private static final float MOON_LIGHT = 5e-3f;
    /** The sky's fields that read the moon's direction (through {@code moonLight}); the rest read the sun alone. */
    private static final java.util.Set<String> FOLLOWS_MOON = java.util.Set.of("moonLight", "zenith", "horizon",
            "clearZenith", "clearHorizon", "earthShadowColor", "skyColor", "ambient", "keyLight", "exposure");
    /** Colours and levels that are smooth functions of the sun's elevation in degrees. */
    private static final float LIGHT = 5e-5f;

    @BeforeAll
    static void requireNative() {
        assumeTrue(MasonAtmosphere.isAvailable(), () -> "Mason atmosphere unavailable: " + MasonAtmosphere.unavailableReason());
    }

    private static void assertNear(Vector3f expected, Vector3f actual, float eps, String what) {
        assertEquals(expected.x, actual.x, eps, what + ".x");
        assertEquals(expected.y, actual.y, eps, what + ".y");
        assertEquals(expected.z, actual.z, eps, what + ".z");
    }

    @Test
    void theClockAdvancesToTheSameTick() {
        Random random = new Random(125);
        for (int run = 0; run < 40; run++) {
            long start = run == 0 ? 0 : random.nextLong(5_000L * TimeOfDay.TICKS_PER_DAY);
            TimeOfDay now = new TimeOfDay(start);
            FrozenTimeOfDay then = new FrozenTimeOfDay(start);
            float speed = run % 4 == 0 ? 1f : random.nextFloat() * 40f;
            now.setTimeSpeed(speed);
            then.setTimeSpeed(speed);
            for (int step = 0; step < 4000; step++) {
                // Frame steps (a 144 Hz frame is 0.07 of a tick), server steps and the odd stall.
                float dt = switch (step % 3) {
                    case 0 -> 1f / 144f;
                    case 1 -> 0.05f;
                    default -> random.nextFloat() * (step % 97 == 0 ? 3f : 0.02f);
                };
                now.update(dt);
                then.update(dt);
                assertEquals(then.getTotalTicks(), now.getTotalTicks(), "run " + run + " step " + step);
            }
            assertEquals(then.getDay(), now.getDay());
            assertEquals(then.getTicks(), now.getTicks());
            assertEquals(then.getTimeString(), now.getTimeString());
            assertEquals(then.isDay(), now.isDay());
        }
    }

    @Test
    void aFrozenClockAndASetOneAgree() {
        TimeOfDay now = new TimeOfDay(5000);
        FrozenTimeOfDay then = new FrozenTimeOfDay(5000);
        now.update(0.03f); // leaves a fraction of a tick behind
        then.update(0.03f);
        now.setFrozen(true);
        then.setFrozen(true);
        now.update(10f);
        then.update(10f);
        assertEquals(then.getTotalTicks(), now.getTotalTicks());
        now.setFrozen(false);
        then.setFrozen(false);
        // Setting the time drops the carried fraction on both sides.
        now.setTimeOfDayTicks(-250);
        then.setTimeOfDayTicks(-250);
        assertEquals(then.getTotalTicks(), now.getTotalTicks());
        for (int i = 0; i < 300; i++) {
            now.update(0.013f);
            then.update(0.013f);
            assertEquals(then.getTotalTicks(), now.getTotalTicks(), "step " + i);
        }
        now.setTicks(7L * TimeOfDay.TICKS_PER_DAY + 23_999);
        then.setTicks(7L * TimeOfDay.TICKS_PER_DAY + 23_999);
        now.update(0.2f);
        then.update(0.2f);
        assertEquals(then.getTotalTicks(), now.getTotalTicks());
        assertEquals(8, now.getDay());
    }

    @Test
    void aClientClockConvergesOnItsServerTheSameWay() {
        Random random = new Random(388);
        for (int run = 0; run < 60; run++) {
            long start = random.nextLong(40L * TimeOfDay.TICKS_PER_DAY);
            TimeOfDay now = new TimeOfDay(start);
            FrozenTimeOfDay then = new FrozenTimeOfDay(start);
            // A server a little ahead or behind (sometimes across midnight, sometimes far off), ticking on.
            long server = Math.max(0, start + random.nextInt(-600, 600));
            if (run % 7 == 0) server = Math.max(0, start % TimeOfDay.TICKS_PER_DAY - 23_900);
            for (int sync = 0; sync < 80; sync++) {
                now.nudgeTo(server);
                then.nudgeTo(server);
                assertEquals(then.getTotalTicks(), now.getTotalTicks(), "run " + run + " sync " + sync);
                now.update(0.05f);
                then.update(0.05f);
                assertEquals(then.getTotalTicks(), now.getTotalTicks(), "run " + run + " sync " + sync);
                server += 1 + random.nextInt(3);
            }
        }
    }

    @Test
    void theSunAndTheSkysTurnAreWhereTheyWere() {
        Vector3f pole = TimeOfDay.celestialPole(), frozenPole = FrozenTimeOfDay.celestialPole();
        assertNear(frozenPole, pole, 0f, "pole");
        for (int tick = 0; tick < TimeOfDay.TICKS_PER_DAY; tick += 7) {
            TimeOfDay now = new TimeOfDay(3L * TimeOfDay.TICKS_PER_DAY + tick);
            FrozenTimeOfDay then = new FrozenTimeOfDay(3L * TimeOfDay.TICKS_PER_DAY + tick);
            assertEquals(then.getNormalizedTime(), now.getNormalizedTime());
            assertNear(then.getSunDirection(), now.getSunDirection(), DIRECTION, "sun at " + tick);
            assertEquals(FrozenTimeOfDay.skyAngle(then.getNormalizedTime()), TimeOfDay.skyAngle(now.getNormalizedTime()),
                    DIRECTION, "sky angle at " + tick);
            assertEquals(then.getAmbientLightLevel(), now.getAmbientLightLevel(), LIGHT, "ambient at " + tick);
        }
        // Any progress, not only a clock's: beyond one day and before it.
        for (float p = -1.5f; p < 2.5f; p += 0.0137f) {
            assertNear(FrozenTimeOfDay.directionAt(p), TimeOfDay.directionAt(p), DIRECTION, "direction at " + p);
        }
        for (float y = -1f; y <= 1f; y += 0.004f) {
            assertEquals(FrozenTimeOfDay.ambientAt(y), TimeOfDay.ambientAt(y), LIGHT, "ambient for sun y " + y);
        }
    }

    @Test
    void theMoonKeepsItsMonthAndItsPlace() {
        for (long day = 0; day < 2L * MoonCycle.CYCLE_DAYS + 3; day++) {
            for (int tick = 0; tick < TimeOfDay.TICKS_PER_DAY; tick += 211) {
                TimeOfDay now = new TimeOfDay(day * TimeOfDay.TICKS_PER_DAY + tick);
                FrozenTimeOfDay then = new FrozenTimeOfDay(day * TimeOfDay.TICKS_PER_DAY + tick);
                String at = "day " + day + " tick " + tick;
                float phase = FrozenMoonCycle.phase(then);
                assertEquals(phase, MoonCycle.phase(now), 1e-6f, "phase, " + at);
                assertEquals(phase, MoonCycle.phase(day, tick), 1e-6f, "phase, " + at);
                Vector3f moon = MoonCycle.direction(now);
                assertNear(exactMoon(then), moon, MOON_EXACT, "moon against the exact rotation, " + at);
                assertNear(FrozenMoonCycle.direction(then), moon, OLD_MOON_ERROR, "moon, " + at);
            }
        }
        assertEquals(FrozenMoonCycle.CYCLE_DAYS, MoonCycle.CYCLE_DAYS);
        // A far day: the month still closes on itself.
        assertEquals(FrozenMoonCycle.phase(999_999_937L, 4321), MoonCycle.phase(999_999_937L, 4321), 1e-6f);
        for (float phase = 0f; phase < 1f; phase += 0.001f) {
            assertEquals(FrozenMoonCycle.elongation(phase), MoonCycle.elongation(phase), 1e-6f);
            assertEquals(FrozenMoonCycle.illuminatedFraction(phase), MoonCycle.illuminatedFraction(phase), 1e-6f);
            assertEquals(FrozenMoonCycle.relativeBrightness(phase), MoonCycle.relativeBrightness(phase), 1e-6f);
            assertEquals(FrozenMoonCycle.phaseName(phase), MoonCycle.phaseName(phase));
        }
    }

    /** The old sun turned back about the pole by the old elongation, in double: where the moon exactly is. */
    private static Vector3f exactMoon(FrozenTimeOfDay then) {
        Vector3f v = then.getSunDirection(), k = FrozenTimeOfDay.celestialPole();
        double angle = -(double) FrozenMoonCycle.elongation(FrozenMoonCycle.phase(then));
        double c = Math.cos(angle), s = Math.sin(angle);
        double dot = (double) k.x * v.x + (double) k.y * v.y + (double) k.z * v.z;
        // Rodrigues: v cos + (k x v) sin + k (k . v)(1 - cos).
        return new Vector3f(
                (float) (v.x * c + ((double) k.y * v.z - (double) k.z * v.y) * s + k.x * dot * (1 - c)),
                (float) (v.y * c + ((double) k.z * v.x - (double) k.x * v.z) * s + k.y * dot * (1 - c)),
                (float) (v.z * c + ((double) k.x * v.y - (double) k.y * v.x) * s + k.z * dot * (1 - c)));
    }

    /**
     * Every field of the sky's light, through a whole month, a few ticks apart through the twilights: the sun's
     * fields to rounding, the moon's within the old moon's own error (the curves themselves, fed identical
     * inputs, are compared to rounding by {@code SkyLightCurvesParityTest}).
     */
    @Test
    void theSkysLightIsWhatItWas() throws ReflectiveOperationException {
        int compared = 0;
        for (long day = 0; day < MoonCycle.CYCLE_DAYS; day++) {
            for (int tick = 0; tick < TimeOfDay.TICKS_PER_DAY; tick += 53) {
                long total = day * TimeOfDay.TICKS_PER_DAY + tick;
                SkyLight now = SkyLight.of(new TimeOfDay(total));
                FrozenSkyLight then = FrozenSkyLight.of(new FrozenTimeOfDay(total));
                String at = "day " + day + " tick " + tick;
                for (RecordComponent field : SkyLight.class.getRecordComponents()) {
                    Object a = field.getAccessor().invoke(now);
                    Object b = FrozenSkyLight.class.getMethod(field.getName()).invoke(then);
                    String what = field.getName() + ", " + at;
                    float light = FOLLOWS_MOON.contains(field.getName()) ? MOON_LIGHT : LIGHT;
                    if (a instanceof Vector3f v) {
                        boolean moon = field.getName().equals("moonDir")
                                || (field.getName().equals("keyDir") && now.keyIsMoon());
                        assertNear((Vector3f) b, v, moon ? OLD_MOON_ERROR : light, what);
                    } else if (a instanceof Float f) {
                        assertEquals((Float) b, f, light, what);
                    } else {
                        assertEquals(b, a, what);
                    }
                    compared++;
                }
            }
        }
        assertTrue(compared > 90_000, "compared " + compared + " fields");
        assertEquals(FrozenSkyLight.class.getRecordComponents().length, SkyLight.class.getRecordComponents().length);
    }
}
