package com.stonebreak.world.weather;

import com.stonebreak.frozen.FrozenCloudColumn;
import com.stonebreak.frozen.FrozenCloudField;
import com.stonebreak.frozen.FrozenLightningScheduler;
import com.stonebreak.frozen.FrozenNoiseGenerator;
import com.stonebreak.frozen.FrozenTerrainFlow;
import com.stonebreak.frozen.FrozenTerrainRelief;
import com.stonebreak.frozen.FrozenWeatherBias;
import com.stonebreak.frozen.FrozenWeatherMap;
import com.stonebreak.frozen.FrozenWeatherMode;
import com.stonebreak.frozen.FrozenWeatherState;
import com.stonebreak.frozen.FrozenWeatherZone;
import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The weather's clock, its map, the relief, rain and lightning through the classes the game uses, against the Java they were, to the last bit. */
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

    private static FrozenCloudColumn then(CloudColumn c) {
        return new FrozenCloudColumn(c.density(), c.type() == null ? null : com.stonebreak.frozen.FrozenCloudType.valueOf(c.type().name()), c.baseY(), c.topY(),
                c.build(), c.wet());
    }

    private static FrozenWeatherBias then(WeatherBias b) {
        return new FrozenWeatherBias(b.coverage(), b.wetness(), b.inversion(), b.instability());
    }

    private static WeatherZone zone(Random random, double span) {
        return new WeatherZone(random.nextDouble(-span, span), random.nextDouble(-span, span), random.nextFloat(50f, 2500f), WeatherMode.values()[random.nextInt(4)]);
    }

    @Test
    void theModes() {
        for (WeatherMode mode : WeatherMode.values()) {
            assertEquals(mode.ordinal(), then(mode).ordinal());
            assertEquals(then(mode).fixedBias(), then(mode.fixedBias()));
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

    private static float[] interleaved(FrozenWeatherMap map) {
        float[] out = new float[4 * map.coverage().length];
        for (int i = 0; i < map.coverage().length; i++) {
            out[4 * i] = map.coverage()[i];
            out[4 * i + 1] = map.wetness()[i];
            out[4 * i + 2] = map.inversion()[i];
            out[4 * i + 3] = map.instability()[i];
        }
        return out;
    }

    /** A camera that walks and jumps while the weather is changed: map, columns, rain and lightning. */
    @Test
    void whatAClientSees() {
        long seed = 42L;
        Random random = new Random(3);
        FrozenCloudField field = new FrozenCloudField(seed);
        FrozenWeatherState state = new FrozenWeatherState(900, FrozenWeatherMode.AUTO);
        FrozenWeatherMap map = new FrozenWeatherMap();
        map.snap(field, state, 0, 0);
        FrozenLightningScheduler lightning = new FrozenLightningScheduler(seed);
        ClientWeather now = new ClientWeather(seed, 900, WeatherMode.AUTO);
        double x = 0, z = 0;
        boolean focused = false;
        int strikes = 0, wet = 0, versions = 0;
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment texels = arena.allocate(ValueLayout.JAVA_FLOAT, 4L * WeatherMap.SIZE * WeatherMap.SIZE);
            for (int frame = 0; frame < 700; frame++) {
                float step = random.nextFloat(0f, 0.3f);
                if (frame % 40 == 11) {
                    WeatherMode mode = WeatherMode.values()[(frame / 40 + 3) % 5];
                    List<WeatherZone> zones = List.of(new WeatherZone(x + 800, z, 1500f, WeatherMode.STORM), new WeatherZone(x - 900, z + 300, 700f, WeatherMode.CLEAR));
                    double server = state.seconds() + random.nextDouble(-3, 30);
                    state.nudgeTo(server);
                    state.setMode(then(mode));
                    state.setZones(then(zones));
                    now.sync(server, mode, zones);
                }
                double before = state.seconds();
                state.advance(step);
                map.update(field, state, x, z, step);
                now.update(step);
                double far = frame % 90 == 60 ? 20_000 : 12, nx = x + random.nextDouble(-far, far), nz = z + random.nextDouble(-far, far);
                boolean jumped = !focused || Math.abs(nx - x) + Math.abs(nz - z) > FrozenWeatherMap.PERIOD_BLOCKS / 4.0;
                x = nx;
                z = nz;
                focused = true;
                if (jumped) map.snap(field, state, x, z);
                now.focus(x, z, null);

                assertEquals(map.version(), now.map().version());
                assertEquals(map.hasDeck(), now.map().hasDeck());
                if (map.version() != versions) {
                    versions = map.version();
                    now.map().texels(texels);
                    assertArrayEquals(interleaved(map), texels.toArray(ValueLayout.JAVA_FLOAT));
                }
                FrozenLightningScheduler.Columns columns = (sx, sz, seconds) -> FrozenTerrainFlow.columnAt(field, map.sample(sx, sz), FrozenTerrainRelief.Sample.FLAT, sx, sz, seconds);
                for (int k = 0; k < 20; k++) {
                    double at = x + random.nextDouble(-3000, 3000), to = z + random.nextDouble(-3000, 3000);
                    assertEquals(map.sample(at, to), then(now.map().sample(at, to)));
                    FrozenCloudColumn column = columns.at(at, to, state.seconds());
                    assertEquals(column, then(now.columnAt(at, to)));
                    assertEquals(column.precipitation(), now.precipitationAt(at, to));
                    if (column.precipitation() > 0f) wet++;
                }
                // A frame's lightning, and now and then that of a long gap.
                double from = frame % 10 == 0 ? before - 9 : before;
                List<FrozenLightningScheduler.Strike> bolts = lightning.strikesBetween(from, state.seconds(), x, z, 1500, columns);
                assertEquals(bolts, now.strikesBetween(from, state.seconds(), x, z, 1500).stream()
                        .map(s -> new FrozenLightningScheduler.Strike(s.seconds(), s.x(), s.z(), s.seed())).toList());
                strikes += bolts.size();
            }
        }
        assertTrue(strikes > 20 && wet > 500, strikes + " strikes, " + wet + " wet places");
    }

    @Test
    void theGridOfRainIsTheSameRain() {
        ClientWeather weather = new ClientWeather(5L, 100, WeatherMode.STORM);
        float[] rain = new float[12 * 12];
        int[] base = new int[12 * 12];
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

    /** Both reliefs over the same mountains, once they have worked out what they were asked for; then a server's rain over them. */
    @Test
    void theReliefAndTheRainOverIt() throws Exception {
        FrozenNoiseGenerator noise = new FrozenNoiseGenerator(9, 3, 0.5, 2.0);
        TerrainRelief.HeightSource heights = (x0, z0, count, stride, out) -> {
            for (int ix = 0; ix < count; ix++) {
                for (int iz = 0; iz < count; iz++) {
                    out[ix * count + iz] = (int) TerrainReliefParityTest.mountains(noise, Math.floorDiv(x0 + ix * stride, 12), Math.floorDiv(z0 + iz * stride, 12));
                }
            }
        };
        Random random = new Random(4);
        try (TerrainRelief now = new TerrainRelief(heights, 1); FrozenTerrainRelief old = new FrozenTerrainRelief(heights::sample, 1)) {
            double[] places = {500, 500, -3000, 9000};
            now.focus(places);
            old.focusTiles(java.util.Set.of(FrozenTerrainRelief.tileAt(500, 500), FrozenTerrainRelief.tileAt(-3000, 9000)));
            int tx = Math.floorDiv(-3000, 768), tz = Math.floorDiv(9000, 768);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    int x = dx, z = dz;
                    until(() -> now.has(x, z) && old.tile(x, z) != null && now.has(tx + x, tz + z) && old.tile(tx + x, tz + z) != null);
                }
            }
            FrozenTerrainRelief.Tile tile = old.tile(tx, tz);
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment height = arena.allocate(ValueLayout.JAVA_FLOAT, 4096), flow = arena.allocate(ValueLayout.JAVA_FLOAT, 4 * 4096);
                assertTrue(now.writeTile(tx, tz, height, flow));
                int[] channels = {FrozenTerrainRelief.PILEUP, FrozenTerrainRelief.SHIFT_X, FrozenTerrainRelief.SHIFT_Z, FrozenTerrainRelief.STEER};
                for (int k = 0; k < 4096; k++) {
                    assertEquals(tile.at(FrozenTerrainRelief.HEIGHT, k % 64, k / 64), height.getAtIndex(ValueLayout.JAVA_FLOAT, k));
                    for (int c = 0; c < 4; c++) assertEquals(tile.at(channels[c], k % 64, k / 64), flow.getAtIndex(ValueLayout.JAVA_FLOAT, 4 * k + c));
                }
            }
            FrozenCloudField field = new FrozenCloudField(7L);
            FrozenWeatherState state = new FrozenWeatherState(50, FrozenWeatherMode.AUTO);
            CloudField clouds = new CloudField(7L);
            WeatherState weather = new WeatherState(50, WeatherMode.AUTO);
            WeatherZone storm = new WeatherZone(0, 0, 9000f, WeatherMode.STORM);
            state.placeZone(then(storm));
            weather.placeZone(storm);
            int count = 8000, wet = 0, steered = 0;
            double[] at = new double[2 * count];
            for (int i = 0; i < count; i++) {
                at[2 * i] = (i % 2 == 0 ? 500 : -3000) + random.nextDouble(-1300, 1300);
                at[2 * i + 1] = (i % 2 == 0 ? 500 : 9000) + random.nextDouble(-1300, 1300);
            }
            float[] rain = new float[count];
            int[] top = new int[count];
            clouds.rain(weather, now, at, rain, top);
            for (int i = 0; i < count; i++) {
                double x = at[2 * i], z = at[2 * i + 1];
                FrozenTerrainRelief.Sample ground = old.sample(x, z);
                TerrainRelief.Sample s = now.sample(x, z);
                assertEquals(ground, new FrozenTerrainRelief.Sample(s.height(), s.smooth(), s.gradX(), s.gradZ(), s.pileup(), s.shiftX(), s.shiftZ(), s.steer()));
                FrozenCloudColumn column = FrozenTerrainFlow.columnAt(field, field.bias(state.mode(), state.zones(), x, z, state.seconds()), ground, x, z, state.seconds());
                assertEquals(column.precipitation(), rain[i]);
                assertEquals(column.topY(), top[i]);
                if (rain[i] > 0f) wet++;
                if (ground.steer() > 0.01f) steered++;
            }
            assertTrue(wet > 500 && steered > 500, wet + " wet, " + steered + " steered");

            // The places move on: old tiles go, new ones come.
            now.focus(1e5, 1e5);
            until(() -> !now.has(0, 0) && now.has(130, 130));
            assertEquals(TerrainRelief.Sample.FLAT, now.sample(500, 500));
        }
    }

    private static void until(BooleanSupplier done) throws InterruptedException {
        long deadline = System.nanoTime() + 60_000_000_000L;
        while (!done.getAsBoolean()) {
            assertTrue(System.nanoTime() < deadline, "the worker is done");
            Thread.sleep(2);
        }
    }

    /** Heights that cannot be had leave the ground flat, and a closed relief lets its worker go. */
    @Test
    void groundNobodyKnowsIsFlat() throws Exception {
        TerrainRelief relief = new TerrainRelief((x0, z0, count, stride, out) -> {
            java.util.Arrays.fill(out, 300);
            throw new com.stonebreak.world.generation.TerrainClosedException("closing");
        }, 0);
        relief.focus(10, 10);
        until(() -> relief.has(0, 0));
        assertEquals(TerrainRelief.Sample.FLAT, relief.sample(300, 300));
        relief.close();
        relief.focus(5000, 5000);
        Thread worker = Thread.getAllStackTraces().keySet().stream().filter(t -> t.getName().equals("TerrainRelief")).findAny().orElse(null);
        if (worker != null) worker.join(20_000);
        assertTrue(relief.has(0, 0), "what is known stays");
        assertEquals(TerrainRelief.Sample.FLAT, relief.sample(5000, 5000));
    }
}
