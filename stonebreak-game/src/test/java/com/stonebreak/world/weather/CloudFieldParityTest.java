package com.stonebreak.world.weather;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.WeatherAbi;
import com.stonebreak.abi.WeatherAbi.sbg_bias;
import com.stonebreak.abi.WeatherAbi.sbg_cloud_channels;
import com.stonebreak.abi.WeatherAbi.sbg_cloud_column;
import com.stonebreak.abi.WeatherAbi.sbg_cloud_type;
import com.stonebreak.abi.WeatherAbi.sbg_weather_zone;
import com.stonebreak.frozen.FrozenCloudCells;
import com.stonebreak.frozen.FrozenCloudColumn;
import com.stonebreak.frozen.FrozenCloudField;
import com.stonebreak.frozen.FrozenCloudType;
import com.stonebreak.frozen.FrozenInversion;
import com.stonebreak.frozen.FrozenWeatherBias;
import com.stonebreak.frozen.FrozenWeatherMode;
import com.stonebreak.frozen.FrozenWeatherZone;
import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The cloud field in C++ ({@code stonebreak/weather.h}) against the Java it was, to the last bit. */
class CloudFieldParityTest {

    private static final long[] SEEDS = {0L, 987654321L, -1L, Long.MIN_VALUE, 0x123456789ABCDEFL};

    /** A seed's field in both languages. */
    private record Fields(FrozenCloudField then, MemorySegment now) {
        static Fields of(long seed, float inversion) {
            return new Fields(new FrozenCloudField(seed), WeatherAbi.sbg_clouds_create(seed, inversion).reinterpret(Arena.ofAuto(), WeatherAbi::sbg_clouds_destroy));
        }

        static Fields of(long seed) {
            return of(seed, Float.NaN);
        }
    }

    private static FrozenCloudField.Channels channels(MemorySegment ch) {
        return new FrozenCloudField.Channels(sbg_cloud_channels.get_cumulus(ch), sbg_cloud_channels.get_wetness(ch), sbg_cloud_channels.get_detail(ch),
                sbg_cloud_channels.get_organisation(ch), sbg_cloud_channels.get_cell(ch));
    }

    private static FrozenWeatherBias bias(MemorySegment b) {
        return new FrozenWeatherBias(sbg_bias.get_coverage(b), sbg_bias.get_wetness(b), sbg_bias.get_inversion(b), sbg_bias.get_instability(b));
    }

    private static MemorySegment in(Scratch s, FrozenWeatherBias b) {
        return s.floats(b.coverage(), b.wetness(), b.inversion(), b.instability());
    }

    private static FrozenCloudColumn column(MemorySegment c) {
        int type = sbg_cloud_column.get_type(c);
        return new FrozenCloudColumn(sbg_cloud_column.get_density(c), type < 0 ? null : FrozenCloudType.values()[type], sbg_cloud_column.get_base_y(c),
                sbg_cloud_column.get_top_y(c), sbg_cloud_column.get_build(c), sbg_cloud_column.get_wet(c));
    }

    @Test
    void theRawNoiseOfEveryCell() {
        Random random = new Random(1);
        for (long seed : SEEDS) {
            Fields f = Fields.of(seed);
            for (int i = 0; i < 60; i++) {
                int span = i < 40 ? 100_000 : 400_000_000;
                int x = random.nextInt(-span, span), z = random.nextInt(-span, span), width = random.nextInt(1, 40), height = random.nextInt(1, 12);
                try (Scratch s = Scratch.open()) {
                    MemorySegment raw = s.bytes(4L * width * height), life = s.bytes(4L * width * height);
                    GameLibrary.check(WeatherAbi.sbg_clouds_rows(f.now, x, z, width, height, raw, life));
                    for (int k = 0; k < width * height; k++) {
                        assertEquals(f.then.raw(x + k % width, z + k / width), raw.getAtIndex(ValueLayout.JAVA_INT, k));
                        assertEquals(f.then.rawLife(x + k % width, z + k / width), life.getAtIndex(ValueLayout.JAVA_INT, k));
                    }
                }
            }
        }
    }

    @Test
    void theBakedCells() {
        MemorySegment baked = WeatherAbi.sbg_cloud_cells().reinterpret(FrozenCloudCells.SIZE * FrozenCloudCells.SIZE);
        assertArrayEquals(FrozenCloudCells.texels(), baked.toArray(ValueLayout.JAVA_BYTE));
        Random random = new Random(2);
        for (int i = 0; i < 200_000; i++) {
            double span = i % 2 == 0 ? 2000 : 3e7, x = random.nextDouble(-span, span), z = random.nextDouble(-span, span);
            assertEquals(FrozenCloudCells.sample(x, z), WeatherAbi.sbg_cloud_cell(x, z));
        }
    }

    @Test
    void howFarTheCloudsHaveTurnedAndDrifted() {
        Random random = new Random(3);
        for (int i = 0; i < 300_000; i++) {
            double seconds = i % 3 == 0 ? i * 0.05 : random.nextDouble(-1000, 1e8), at = random.nextDouble(-1e7, 1e7);
            try (Scratch s = Scratch.open()) {
                MemorySegment out = s.bytes(24);
                WeatherAbi.sbg_cloud_life(seconds, out);
                float[] l = Scratch.floats(out, 6);
                assertEquals(FrozenCloudField.Life.at(seconds), new FrozenCloudField.Life(l[0], l[1], l[2], l[3], l[4], l[5]), () -> "at " + seconds);
            }
            assertEquals(FrozenCloudField.driftX(seconds), WeatherAbi.sbg_cloud_drift_x(seconds));
            assertEquals(FrozenCloudField.driftZ(seconds), WeatherAbi.sbg_cloud_drift_z(seconds));
            assertEquals(FrozenCloudField.cellX(at, seconds), WeatherAbi.sbg_cloud_cell_x(at, seconds));
            assertEquals(FrozenCloudField.cellZ(at, seconds), WeatherAbi.sbg_cloud_cell_z(at, seconds));
        }
        assertEquals(FrozenCloudField.cellX(Double.NaN, 0), WeatherAbi.sbg_cloud_cell_x(Double.NaN, 0));
        assertEquals(FrozenCloudField.cellX(1e300, 0), WeatherAbi.sbg_cloud_cell_x(1e300, 0));
        assertEquals(FrozenCloudField.cellX(-1e300, 0), WeatherAbi.sbg_cloud_cell_x(-1e300, 0));
    }

    @Test
    void theChannelsOfAPlace() {
        Random random = new Random(4);
        for (long seed : SEEDS) {
            Fields f = Fields.of(seed);
            for (int i = 0; i < 4000; i++) {
                double span = i % 4 == 0 ? 2e7 : 20_000;
                double x = random.nextDouble(-span, span), z = random.nextDouble(-span, span), seconds = random.nextDouble(0, 3e6);
                float instability = i % 50 == 0 ? Float.NaN : random.nextFloat(-0.2f, 1.2f);
                int cellX = (int) x, cellZ = (int) z;
                try (Scratch s = Scratch.open()) {
                    MemorySegment out = s.bytes(sbg_cloud_channels.BYTES);
                    GameLibrary.check(WeatherAbi.sbg_clouds_sample(f.now, x, z, seconds, instability, out));
                    assertEquals(f.then.sample(x, z, seconds, instability), channels(out));
                    GameLibrary.check(WeatherAbi.sbg_clouds_in_cell(f.now, cellX, cellZ, seconds, instability, out));
                    assertEquals(f.then.channelsAt(cellX, cellZ, seconds, instability), channels(out));
                }
            }
        }
    }

    @Test
    void theColumnOfChannelsUnderAnyWeather() {
        Random random = new Random(5);
        int clear = 0, decked = 0, holes = 0;
        int[] types = new int[FrozenCloudType.values().length];
        for (int i = 0; i < 1_000_000; i++) {
            FrozenCloudField.Channels ch = new FrozenCloudField.Channels(random.nextFloat(), random.nextFloat(), random.nextFloat(), random.nextFloat(), random.nextFloat());
            FrozenWeatherBias b = i % 2 == 0
                    ? new FrozenWeatherBias(random.nextFloat(-1f, 1.2f), random.nextFloat(-0.5f, 0.5f), random.nextFloat(), random.nextFloat())
                    : new FrozenWeatherBias(random.nextFloat(-0.3f, 1f), random.nextFloat(-0.5f, 0f), random.nextFloat(0.5f, 1f), random.nextFloat());
            if (i % 5000 == 0) b = new FrozenWeatherBias(Float.NaN, b.wetness(), b.inversion(), b.instability());
            try (Scratch s = Scratch.open()) {
                MemorySegment channels = s.floats(ch.cumulus(), ch.wetness(), ch.detail(), ch.organisation(), ch.cell()), under = in(s, b);
                MemorySegment out = s.bytes(sbg_cloud_column.BYTES);
                GameLibrary.check(WeatherAbi.sbg_cloud_resolve(channels, under, out));
                FrozenCloudColumn then = FrozenCloudField.resolve(ch, b), now = column(out);
                assertEquals(then, now);
                assertEquals(FrozenCloudField.wetness(ch, b), WeatherAbi.sbg_cloud_wetness(channels, under));
                assertEquals(FrozenCloudField.mass(ch, b), WeatherAbi.sbg_cloud_mass(channels, under));
                float deck = FrozenInversion.deck(ch, b);
                assertEquals(deck, WeatherAbi.sbg_inversion_deck(channels, under));
                assertEquals(then.precipitation(), WeatherAbi.sbg_cloud_rain(now.density(), now.build(), now.wet()));
                if (deck > 0f) {
                    decked++;
                    if (then.density() < 1f) holes++;
                }
                if (then.isClear()) clear++;
                else types[then.type().ordinal()]++;
            }
        }
        for (FrozenCloudType t : FrozenCloudType.values()) assertTrue(types[t.ordinal()] > 5000, t + " only " + types[t.ordinal()]);
        assertTrue(clear > 50_000 && decked > 50_000 && holes > 5000, clear + " clear, " + decked + " decks, " + holes + " thinned");
    }

    @Test
    void theWeatherOfAPlace() {
        Random random = new Random(6);
        int lids = 0, edges = 0, inside = 0;
        for (long seed : SEEDS) {
            Fields free = Fields.of(seed), held = Fields.of(seed, 0.8f);
            for (int i = 0; i < 6000; i++) {
                double span = i % 10 == 0 ? 1e7 : 30_000, x = random.nextDouble(-span, span), z = random.nextDouble(-span, span), seconds = random.nextDouble(0, 1e6);
                FrozenWeatherMode mode = i % 2 == 0 ? FrozenWeatherMode.AUTO : FrozenWeatherMode.values()[random.nextInt(5)];
                List<FrozenWeatherZone> zones = new ArrayList<>();
                for (int k = random.nextInt(4); k > 0; k--) {
                    zones.add(new FrozenWeatherZone(x + random.nextDouble(-1500, 1500), z + random.nextDouble(-1500, 1500), random.nextFloat(100f, 2000f),
                            FrozenWeatherMode.values()[random.nextInt(4)]));
                }
                for (FrozenWeatherZone zone : zones) {
                    float w = zone.weight(x, z);
                    if (w >= 1f) inside++;
                    else if (w > 0f) edges++;
                }
                try (Scratch s = Scratch.open()) {
                    MemorySegment list = s.bytes(sbg_weather_zone.BYTES * Math.max(1, zones.size())), out = s.bytes(sbg_bias.BYTES);
                    for (int k = 0; k < zones.size(); k++) {
                        sbg_weather_zone.set_x(list, sbg_weather_zone.BYTES * k, zones.get(k).x());
                        sbg_weather_zone.set_z(list, sbg_weather_zone.BYTES * k, zones.get(k).z());
                        sbg_weather_zone.set_radius(list, sbg_weather_zone.BYTES * k, zones.get(k).radius());
                        sbg_weather_zone.set_mode(list, sbg_weather_zone.BYTES * k, zones.get(k).mode().ordinal());
                    }
                    GameLibrary.check(WeatherAbi.sbg_clouds_bias(free.now, mode.ordinal(), list, zones.size(), x, z, seconds, out));
                    FrozenWeatherBias then = free.then.bias(mode, zones, x, z, seconds);
                    assertEquals(then, bias(out));
                    if (then.inversion() > FrozenInversion.ONSET) lids++;
                    // A forced inversion is laid over what a mode gives, before zones are mixed.
                    if (zones.isEmpty()) {
                        GameLibrary.check(WeatherAbi.sbg_clouds_bias(held.now, mode.ordinal(), list, 0, x, z, seconds, out));
                        assertEquals(FrozenInversion.force(then, 0.8f), bias(out));
                    }
                }
            }
        }
        assertTrue(lids > 300 && edges > 1000 && inside > 1000, lids + " lids, " + edges + " edges, " + inside + " inside");
    }

    @Test
    void theNumbersTheShadersGet() {
        MemorySegment pointer = Arena.ofAuto().allocate(ValueLayout.ADDRESS);
        assertEquals(FrozenCloudType.values().length, WeatherAbi.sbg_cloud_types(pointer));
        MemorySegment types = pointer.get(ValueLayout.ADDRESS, 0).reinterpret(sbg_cloud_type.BYTES * WeatherAbi.SBG_CLOUD_TYPES);
        for (FrozenCloudType t : FrozenCloudType.values()) {
            long at = sbg_cloud_type.BYTES * t.ordinal();
            assertEquals(t.baseY, sbg_cloud_type.get_base_y(types, at));
            assertEquals(t.maxHeight, sbg_cloud_type.get_max_height(types, at));
            assertEquals(t.sigma, sbg_cloud_type.get_sigma(types, at));
            assertEquals(t.albedo, sbg_cloud_type.get_albedo(types, at));
            assertEquals(t.rain, sbg_cloud_type.get_rain(types, at));
            assertEquals(t.storm, sbg_cloud_type.get_storm(types, at) != 0);
        }
        assertEquals(FrozenCloudType.slabBottom(), WeatherAbi.sbg_cloud_slab_bottom());
        assertEquals(FrozenCloudType.slabTop(), WeatherAbi.sbg_cloud_slab_top());
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(36);
            WeatherAbi.sbg_cloud_sizes(out);
            for (int day = 0; day < 3; day++) assertArrayEquals(FrozenCloudField.sizes(day), Scratch.floats(out.asSlice(12L * day, 12), 3));
            WeatherAbi.sbg_wind(out);
            assertArrayEquals(new float[]{FrozenCloudField.windDirX(), FrozenCloudField.windDirZ()}, Scratch.floats(out, 2));
        }
    }
}
