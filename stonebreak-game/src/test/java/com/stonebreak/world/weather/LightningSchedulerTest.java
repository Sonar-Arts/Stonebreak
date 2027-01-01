package com.stonebreak.world.weather;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Lightning is never sent over the network, so every client must derive the
 * same strikes from the seed and weather clock alone — however it slices time
 * into frames — and strikes may only come out of storm clouds.
 */
class LightningSchedulerTest {

    private static final long SEED = 987654321L;
    private static final double RANGE = 1500;
    /** Most a query looks at. */
    private static final double WINDOW = 10;

    @Test
    void sameSeedAndWindowGiveTheSameStrikes() {
        List<LightningScheduler.Strike> a = weather(WeatherMode.STORM).strikesBetween(1000, 1010, 0, 0, RANGE);
        List<LightningScheduler.Strike> b = weather(WeatherMode.STORM).strikesBetween(1000, 1010, 0, 0, RANGE);
        assertEquals(a, b);
    }

    @Test
    void frameSlicingDoesNotChangeTheStrikes() {
        ClientWeather weather = weather(WeatherMode.STORM);
        List<LightningScheduler.Strike> whole = new ArrayList<>(), sliced = new ArrayList<>();
        for (double start = 500; start < 600; start += WINDOW) {
            whole.addAll(weather.strikesBetween(start, start + WINDOW, 0, 0, RANGE));
            for (double t = start; t < start + WINDOW; t += 1.0 / 60) {
                sliced.addAll(weather.strikesBetween(t, Math.min(t + 1.0 / 60, start + WINDOW), 0, 0, RANGE));
            }
        }
        assertFalse(whole.isEmpty());
        assertEquals(whole, sliced);
    }

    @Test
    void stormsStrikeAndClearSkiesDoNot() {
        ClientWeather storm = weather(WeatherMode.STORM), clear = weather(WeatherMode.CLEAR);
        List<LightningScheduler.Strike> strikes = new ArrayList<>();
        for (double t = 0; t < 600; t += WINDOW) {
            strikes.addAll(storm.strikesBetween(t, t + WINDOW, 0, 0, RANGE));
            assertTrue(clear.strikesBetween(t, t + WINDOW, 0, 0, RANGE).isEmpty());
        }
        // Real storms flash a few times a minute; a sky full of them, tens at most.
        double perMinute = strikes.size() / 10.0;
        assertTrue(perMinute >= 2 && perMinute <= 20, "STORM strikes per minute: " + perMinute);
        for (LightningScheduler.Strike strike : strikes) {
            // Judged at the start of its two seconds.
            CloudColumn col = storm.columnAt(strike.x(), strike.z(), Math.floor(strike.seconds() / 2) * 2);
            assertTrue(!col.isClear() && col.type().storm, "strike outside a storm cell: " + strike);
            assertTrue(Math.hypot(strike.x(), strike.z()) <= RANGE);
        }
    }

    private static ClientWeather weather(WeatherMode mode) {
        return new ClientWeather(SEED, 0, mode);
    }
}
