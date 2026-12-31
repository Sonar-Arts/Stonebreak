package com.stonebreak.world.weather;

import com.stonebreak.world.generation.biomes.BiomeType;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Java side of the weather library: what goes in and comes out is laid out as {@code weather.h} says. What the
 * weather does is tested where it is written ({@code native/tests/weather_test.cpp}).
 */
class NativeWeatherTest {

    private static final NativeWeather.Layout LAYOUT = NativeWeather.LAYOUT;

    private static float raining(NativeWeather weather, WeatherState state) {
        float most = 0f;
        for (int x = 0; x < 6000; x += 100) most = Math.max(most, weather.column(state, x, 0).precipitation());
        return most;
    }

    @Test
    void theLayoutIsRead() {
        assertEquals(12288, LAYOUT.periodBlocks());
        assertTrue(LAYOUT.slabBottom() < LAYOUT.rainBase() && LAYOUT.rainBase() < LAYOUT.lowTop()
                && LAYOUT.lowTop() < LAYOUT.slabTop() && LAYOUT.landCell() > 0, LAYOUT.toString());
        assertTrue(Math.hypot(LAYOUT.windX(), LAYOUT.windZ()) > 0.5 && LAYOUT.epochSeconds() > 60, LAYOUT.toString());
        assertTrue(LAYOUT.leanX() > 0f && LAYOUT.weatherSize() > 0, LAYOUT.toString());
    }

    @Test
    void theStateAndItsZonesReachTheLibrary() {
        try (NativeWeather weather = new NativeWeather(3L)) {
            assertEquals(0f, raining(weather, new WeatherState(0, WeatherMode.CLEAR)));
            assertTrue(raining(weather, new WeatherState(0, WeatherMode.STORM)) > 0.5f);
            assertTrue(raining(weather, new WeatherState(0, WeatherMode.CLEAR,
                    List.of(new WeatherZone(3000, 0, 2500, WeatherMode.STORM)))) > 0.5f, "a storm zone in a clear world");
        }
    }

    @Test
    void theHourAndTheLandReachTheLibrary() {
        try (NativeWeather weather = new NativeWeather(3L)) {
            WeatherState noon = new WeatherState(0, WeatherMode.CLOUDY), night = new WeatherState(0, WeatherMode.CLOUDY);
            noon.setDay(0.36f);
            night.setDay(0.86f);
            assertTrue(cover(weather, noon) > 1.05f * cover(weather, night), "the day's heaps");
            float base = weather.column(noon, 200, 200).baseY();
            for (int x = -2; x < 3; x++) {
                for (int z = -2; z < 3; z++) weather.setLand(x, z, LandClimate.of(BiomeType.DESERT));
            }
            assertTrue(weather.column(noon, 200, 200).baseY() > base + 5f, "dry land lifts the clouds");
        }
    }

    private static float cover(NativeWeather weather, WeatherState state) {
        float sum = 0f;
        for (int x = 0; x < 20000; x += 50) sum += weather.column(state, x, 0).cover();
        return sum;
    }

    @Test
    void aColumnIsCutOffByTheGround() {
        try (NativeWeather weather = new NativeWeather(3L)) {
            weather.update(new WeatherState(0, WeatherMode.STORM), 0, 0, 0f, true);
            for (int x = 0; x < 3000; x += 100) {
                CloudColumn open = weather.column(x, 0, 0, 0f);
                if (open.isClear()) continue;
                assertTrue(open.baseY() >= LAYOUT.slabBottom() && open.baseY() < open.topY()
                        && open.topY() <= LAYOUT.lowTop() && open.cover() <= 1f, open.toString());
                float hill = (open.baseY() + open.topY()) / 2;
                CloudColumn onHill = weather.column(x, 0, 0, hill);
                assertTrue(onHill.baseY() >= hill && onHill.topY() == open.topY(), onHill.toString());
                assertTrue(weather.column(x, 0, 0, open.topY() + 1).isClear(), "a peak through it stands clear");
                return;
            }
            throw new AssertionError("a storm without a cloud");
        }
    }

    @Test
    void mapsAreFilledWhole() {
        try (NativeWeather weather = new NativeWeather(3L)) {
            weather.update(new WeatherState(0, WeatherMode.AUTO), 0, 0, 0f, true);
            FloatBuffer texels = BufferUtils.createFloatBuffer(LAYOUT.weatherSize() * LAYOUT.weatherSize() * 4);
            FloatBuffer high = BufferUtils.createFloatBuffer(texels.capacity());
            float[] span = new float[2];
            weather.texels(texels, high, span);
            assertTrue(span[0] >= LAYOUT.slabBottom() && span[0] < span[1] && span[1] <= LAYOUT.lowTop());
            float base = high.get(high.capacity() - 4);
            assertTrue(base >= span[0] && base < LAYOUT.lowTop(), "base " + base);
            float most = 0f;    // instability in the last row, the last of a texel's four
            for (int i = texels.capacity() - 1; i > texels.capacity() - 4 * LAYOUT.weatherSize(); i -= 4) {
                assertTrue(texels.get(i) >= 0f && texels.get(i) <= 1f, "instability " + texels.get(i));
                most = Math.max(most, texels.get(i));
            }
            assertTrue(most > 0f, "the last row is written");

            // What was prepared on a thread is what is computed at once, and a part of it is that part.
            IntBuffer whole = BufferUtils.createIntBuffer(64 * 64), part = BufferUtils.createIntBuffer(8 * 4);
            weather.preparePattern(2, -32, 5, 64);
            weather.fillPattern(2, -32, 5, 64, 64, whole);
            weather.fillPattern(2, -30, 8, 8, 4, part);
            for (int z = 0; z < 4; z++) {
                for (int x = 0; x < 8; x++) assertEquals(whole.get((z + 3) * 64 + x + 2), part.get(z * 8 + x));
            }
        }
    }

    @Test
    void lightningIsSortedOutByTimeAndRange() {
        try (NativeWeather weather = new NativeWeather(3L)) {
            weather.update(new WeatherState(600, WeatherMode.STORM), 0, 0, 0f, true);
            List<LightningStrike> strikes = weather.strikesBetween(600, 660, 0, 0, 3000);
            assertFalse(strikes.isEmpty());
            for (LightningStrike s : strikes) {
                assertTrue(s.seconds() >= 600 && s.seconds() < 660 && Math.hypot(s.x(), s.z()) <= 3000, s.toString());
            }
        }
    }

    /** Clouds keep the sun after it sets on the ground, high cloud longest, and in red. */
    @Test
    void highCloudIsTheLastToLoseTheSun() {
        float[] rgb = new float[3 * 32];
        assertTrue(NativeWeather.sunlight(sine(50), 1f, 0.85f, rgb));
        assertEquals(0.85f, rgb[0], 0.03f);
        assertTrue(rgb[2] > 0.9f * rgb[0], "near white at noon");
        assertTrue(NativeWeather.sunlight(sine(-0.5), 1f, 1f, rgb));
        assertTrue(rgb[0] > 3f * rgb[1] && rgb[1] > 0f, "red from below at sunset");
        assertTrue(NativeWeather.sunlight(sine(-1.6), 1f, 1f, rgb));
        assertEquals(0f, rgb[0], 1e-6f, "low cloud has lost it");
        assertTrue(rgb[rgb.length - 3] > 0.05f, "the high cloud has not");
        assertFalse(NativeWeather.sunlight(sine(-3.5), 1f, 1f, rgb));
    }

    private static float sine(double degrees) {
        return (float) Math.sin(Math.toRadians(degrees));
    }
}
