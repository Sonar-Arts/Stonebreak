package com.stonebreak.world.celestial;

import com.stonebreak.frozen.FrozenMoonCycle;
import com.stonebreak.frozen.FrozenShadeNight;
import com.stonebreak.world.MoonCycle;
import com.stonebreak.world.ShadeNight;
import com.stonebreak.world.TimeOfDay;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The day and time of a world in C++ ({@code stonebreak/weather.h}) against the Java it was, to the last bit: both run on the engine's model. */
class ClockParityTest {

    private static void same(com.stonebreak.frozen.FrozenTimeOfDay then, TimeOfDay now) {
        assertEquals(then.getTotalTicks(), now.getTotalTicks());
        assertEquals(then.getTicks(), now.getTicks());
        assertEquals(then.getDay(), now.getDay());
        assertEquals(then.getTimeSpeed(), now.getTimeSpeed());
        assertEquals(then.isFrozen(), now.isFrozen());
        assertEquals(then.isDay(), now.isDay());
        assertEquals(then.isNight(), now.isNight());
    }

    private static void sameSky(com.stonebreak.frozen.FrozenTimeOfDay then, TimeOfDay now) {
        assertEquals(then.sky(), now.sky());
        assertEquals(then.getSunDirection(), now.getSunDirection());
        assertEquals(then.getAmbientLightLevel(), now.getAmbientLightLevel());
        assertEquals(then.getNormalizedTime(), now.getNormalizedTime());
        assertEquals(then.getTimeString(), now.getTimeString());
        assertEquals(FrozenShadeNight.fogStrength(then), ShadeNight.fogStrength(now));
        assertEquals(FrozenMoonCycle.phase(then), MoonCycle.phase(now));
        assertEquals(FrozenMoonCycle.direction(then), MoonCycle.direction(now));
        assertEquals(FrozenMoonCycle.phaseName(FrozenMoonCycle.phase(then)), MoonCycle.phaseName(MoonCycle.phase(now)));
    }

    /** What a call throws, or that it throws nothing. */
    private static String thrown(Executable call) {
        try {
            call.execute();
            return "nothing";
        } catch (Throwable t) {
            return t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }

    @Test
    void everyMinuteOfAMonth() {
        for (long ticks = 0; ticks < 9L * TimeOfDay.TICKS_PER_DAY; ticks += 17) {
            sameSky(new com.stonebreak.frozen.FrozenTimeOfDay(ticks), new TimeOfDay(ticks));
        }
        com.stonebreak.frozen.FrozenTimeOfDay then = new com.stonebreak.frozen.FrozenTimeOfDay(TimeOfDay.MAX_TOTAL_TICKS);
        sameSky(then, new TimeOfDay(TimeOfDay.MAX_TOTAL_TICKS));
    }

    @Test
    void aLongRunWithSavesAndJumps() {
        Random random = new Random(1);
        com.stonebreak.frozen.FrozenTimeOfDay then = new com.stonebreak.frozen.FrozenTimeOfDay();
        TimeOfDay now = new TimeOfDay();
        int refused = 0;
        for (int tick = 0; tick < 400_000; tick++) {
            float step = tick % 3 == 0 ? random.nextFloat(0f, 0.1f) : 0.05f;
            then.update(step);
            now.update(step);
            if (random.nextInt(100) == 0) {
                final var t = then;
                final var n = now;
                int what = random.nextInt(9);
                long total = then.getTotalTicks();
                long to = switch (random.nextInt(6)) {
                    case 0 -> -1 - random.nextInt(50_000);
                    case 1 -> TimeOfDay.MAX_TOTAL_TICKS + random.nextInt(-2, 3);
                    case 2 -> random.nextLong(TimeOfDay.MAX_TOTAL_TICKS);
                    default -> Math.max(0, total + random.nextInt(-400, 400));
                };
                float speed = new float[]{1f, 0f, 20f, 1000f, 1000.1f, -1f, Float.NaN, 0.3f}[random.nextInt(8)];
                boolean freeze = random.nextInt(3) == 0;
                String old = thrown(() -> {
                    switch (what) {
                        case 0 -> t.setTicks(to);
                        case 1 -> t.setTimeOfDayTicks(to);
                        case 2, 3, 4 -> t.nudgeTo(to);
                        case 5 -> t.setTimeSpeed(speed);
                        case 6 -> t.setFrozen(freeze);
                        default -> t.update(speed);
                    }
                });
                assertEquals(old, thrown(() -> {
                    switch (what) {
                        case 0 -> n.setTicks(to);
                        case 1 -> n.setTimeOfDayTicks(to);
                        case 2, 3, 4 -> n.nudgeTo(to);
                        case 5 -> n.setTimeSpeed(speed);
                        case 6 -> n.setFrozen(freeze);
                        default -> n.update(speed);
                    }
                }));
                if (!old.equals("nothing")) refused++;
                if (what == 7) { // saved and loaded again: the fraction of a tick is gone
                    then = new com.stonebreak.frozen.FrozenTimeOfDay(then.getTotalTicks());
                    now = new TimeOfDay(now.getTotalTicks());
                }
                sameSky(then, now);
                // Near the end of time the next steps would be refused.
                if (then.getTotalTicks() > TimeOfDay.MAX_TOTAL_TICKS - 100_000_000) {
                    then.setTicks(1000);
                    now.setTicks(1000);
                }
            }
            same(then, now);
        }
        assertTrue(refused > 300, refused + " refused");
    }

    @Test
    void timesAndNames() {
        for (int hour = -2; hour < 27; hour++) {
            for (int minute = -3; minute < 64; minute++) {
                int h = hour, m = minute;
                long[] out = new long[2];
                assertEquals(thrown(() -> out[0] = com.stonebreak.frozen.FrozenTimeOfDay.ticksAtClock(h, m)), thrown(() -> out[1] = TimeOfDay.ticksAtClock(h, m)));
                assertEquals(out[0], out[1]);
            }
        }
        Random random = new Random(2);
        for (int i = 0; i < 300_000; i++) {
            float v = i == 0 ? Float.NaN : random.nextFloat(-3f, 3f);
            assertEquals(FrozenShadeNight.fogStrength(v), ShadeNight.fogStrength(v));
            assertEquals(FrozenMoonCycle.phaseName(v), MoonCycle.phaseName(v));
            float speed = Float.intBitsToFloat(random.nextInt());
            long ticks = random.nextLong() >> random.nextInt(64);
            assertEquals(com.stonebreak.frozen.FrozenTimeOfDay.isValidTimeSpeed(speed), TimeOfDay.isValidTimeSpeed(speed));
            assertEquals(com.stonebreak.frozen.FrozenTimeOfDay.isValidTotalTicks(ticks), TimeOfDay.isValidTotalTicks(ticks));
        }
        assertEquals(com.stonebreak.frozen.FrozenTimeOfDay.AMBIENT_CURVE.keys(), TimeOfDay.AMBIENT_CURVE.keys());
        assertEquals(thrown(() -> new com.stonebreak.frozen.FrozenTimeOfDay(-5)), thrown(() -> new TimeOfDay(-5)));
    }
}
