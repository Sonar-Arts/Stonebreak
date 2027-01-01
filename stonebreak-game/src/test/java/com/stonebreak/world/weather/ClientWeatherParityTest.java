package com.stonebreak.world.weather;

import com.stonebreak.frozen.FrozenWeatherMode;
import com.stonebreak.frozen.FrozenWeatherState;
import com.stonebreak.frozen.FrozenWeatherZone;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The weather's clock, modes and zones through the classes the game uses, against the Java they were, to the last bit; and the grid of rain against its columns. */
class ClientWeatherParityTest {

    private static FrozenWeatherZone then(WeatherZone z) {
        return new FrozenWeatherZone(z.x(), z.z(), z.radius(), FrozenWeatherMode.valueOf(z.mode().name()));
    }

    private static List<FrozenWeatherZone> then(List<WeatherZone> zones) {
        return zones.stream().map(ClientWeatherParityTest::then).toList();
    }

    private static FrozenWeatherMode then(WeatherMode mode) {
        return FrozenWeatherMode.valueOf(mode.name());
    }

    private static WeatherZone zone(Random random, double span) {
        return new WeatherZone(random.nextDouble(-span, span), random.nextDouble(-span, span), random.nextFloat(50f, 2500f), WeatherMode.values()[random.nextInt(4)]);
    }

    @Test
    void theModes() {
        for (WeatherMode mode : WeatherMode.values()) {
            assertEquals(mode.ordinal(), then(mode).ordinal());
        }
        for (String name : new String[]{null, "", " ", "storm", " StOrM\t", "AUTO", "auto ", "clear", "rain", "cloudy", "clouds", "storm!", "\u00e9"}) {
            FrozenWeatherMode old = FrozenWeatherMode.parse(name);
            assertEquals(old == null ? null : old.name(), WeatherMode.parse(name) == null ? null : WeatherMode.parse(name).name(), name);
        }
    }

    @Test
    void zonesInASave() {
        Random random = new Random(1);
        for (int i = 0; i < 3000; i++) {
            List<WeatherZone> zones = new ArrayList<>();
            for (int k = random.nextInt(20); k > 0; k--) {
                double x = switch (random.nextInt(4)) {
                    case 0 -> random.nextInt(-9000, 9000);
                    case 1 -> random.nextInt(-9000, 9000) + 0.5;
                    case 2 -> random.nextDouble(-1e9, 1e9);
                    default -> random.nextDouble(-0.01, 0.01);
                };
                zones.add(new WeatherZone(x, random.nextDouble(-3e7, 3e7), random.nextBoolean() ? 1500f : random.nextFloat(0f, 1e7f), WeatherMode.values()[random.nextInt(4)]));
            }
            String line = FrozenWeatherZone.formatAll(then(zones));
            assertEquals(line, WeatherZone.formatAll(zones));
            assertEquals(zones, WeatherZone.parseAll(line));
            // ... and damaged
            StringBuilder broken = new StringBuilder(line);
            for (int k = random.nextInt(6); k > 0 && !broken.isEmpty(); k--) {
                broken.setCharAt(random.nextInt(broken.length()), ",;.-+eE1 STORMNafd".charAt(random.nextInt(18)));
            }
            assertEquals(FrozenWeatherZone.parseAll(broken.toString()), then(WeatherZone.parseAll(broken.toString())), broken::toString);
        }
        for (String line : new String[]{null, "", "  ", ";", ";;;", "1,2,3,STORM,", "1,2,3,STORM,;", "1,2,3,AUTO", "1,2,3,storm ; 4,5,6,Rain", "NaN,Infinity,-Infinity,CLEAR",
                "1e400,-1e-400,1e50,RAIN", "+1,-.5,5.f,RAIN", "1d,2D,3F,RAIN", ".,1,1,RAIN", "1,,1,RAIN", " 1 , 2 , 3 , RAIN ", "--1,1,1,RAIN", "+-1,1,1,RAIN", "1e,1,1,RAIN"}) {
            assertEquals(FrozenWeatherZone.parseAll(line), then(WeatherZone.parseAll(line)), line);
        }
    }

    @Test
    void theWeatherOfAWorldTickByTick() {
        Random random = new Random(2);
        FrozenWeatherState old = new FrozenWeatherState(1234.5, FrozenWeatherMode.AUTO);
        WeatherState now = new WeatherState(1234.5, WeatherMode.AUTO);
        int lifted = 0;
        for (int tick = 0; tick < 200_000; tick++) {
            float step = tick % 1000 == 7 ? -0.05f : tick % 1000 == 8 ? Float.NaN : random.nextBoolean() ? 0.05f : random.nextFloat(0f, 0.2f);
            old.advance(step);
            now.advance(step);
            switch (random.nextInt(200)) {
                case 0 -> {
                    double server = old.seconds() + random.nextDouble(-14, 14);
                    old.nudgeTo(server);
                    now.nudgeTo(server);
                }
                case 1 -> {
                    double to = tick % 5 == 0 ? Double.NaN : tick % 7 == 0 ? Double.POSITIVE_INFINITY : random.nextDouble(0, 1e7);
                    old.setSeconds(to);
                    now.setSeconds(to);
                }
                case 2, 3, 4, 5, 6 -> {
                    WeatherZone zone = zone(random, 12_000);
                    old.placeZone(then(zone));
                    now.placeZone(zone);
                }
                case 7 -> {
                    double x = random.nextDouble(-12_000, 12_000), z = random.nextDouble(-12_000, 12_000);
                    int gone = old.clearZonesAt(x, z);
                    assertEquals(gone, now.clearZonesAt(x, z));
                    lifted += gone;
                }
                case 8 -> {
                    if (tick % 4 != 0) continue;
                    WeatherMode mode = WeatherMode.values()[random.nextInt(5)];
                    old.setMode(then(mode));
                    now.setMode(mode);
                }
                case 9 -> {
                    if (tick % 4 != 0) continue;
                    List<WeatherZone> zones = new ArrayList<>();
                    for (int k = random.nextInt(25); k > 0; k--) zones.add(zone(random, 20_000));
                    old.setZones(then(zones));
                    now.setZones(zones);
                }
                default -> { }
            }
            assertEquals(old.seconds(), now.seconds());
            if (tick % 50 == 0) {
                assertEquals(old.mode(), then(now.mode()));
                assertEquals(old.zones(), then(now.zones()));
            }
        }
        assertTrue(lifted > 20, lifted + " zones lifted");
    }

    @Test
    void theGridOfRainIsTheSameRain() {
        ClientWeather weather = new ClientWeather(5L, 100, WeatherMode.STORM);
        float[] rain = new float[12 * 12];
        float[] base = new float[12 * 12];
        int wet = 0;
        for (int at = -40_000; at < 40_000; at += 4001) {
            weather.precipitation(at, -at / 3, 7, 12, rain, base);
            for (int k = 0; k < rain.length; k++) {
                CloudColumn column = weather.columnAt(at + k % 12 * 7, -at / 3 + k / 12 * 7);
                assertEquals(column.precipitation(), rain[k]);
                assertEquals(column.baseY(), base[k]);
                if (rain[k] > 0f) wet++;
            }
        }
        assertTrue(wet > 100, wet + " wet places");
    }
}
