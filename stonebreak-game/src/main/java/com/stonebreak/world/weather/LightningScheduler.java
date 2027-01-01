package com.stonebreak.world.weather;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.WeatherAbi;
import com.stonebreak.abi.WeatherAbi.sbg_strike;

import java.lang.foreign.MemorySegment;
import java.util.List;
import java.util.stream.IntStream;

/**
 * Where and when lightning strikes, with no network traffic: a hash of the seed, the weather clock and the place decides, and the strike only lands
 * if the cloud there is a storm cloud ({@code native/src/game/weather/lightning.cpp}). Every client with the same seed and
 * weather clock sees the same bolt at the same moment.
 */
public final class LightningScheduler {

    /**
     * One strike.
     *
     * @param seconds weather time of the flash
     * @param x       world position of the bolt
     * @param z       world position of the bolt
     * @param seed    per-strike randomness for the bolt's shape and sound
     */
    public record Strike(double seconds, double x, double z, long seed) {}

    private LightningScheduler() {}

    /**
     * Strikes with {@code from <= seconds < to} within {@code range} blocks of world column ({@code x}, {@code z}), in time order; of more than ten
     * seconds (a stall, a clock snap) only the last ten.
     */
    static List<Strike> strikesBetween(CloudField field, WeatherMap map, TerrainRelief relief, double from, double to, double x, double z, double range) {
        int cap = 64;
        while (true) {
            try (Scratch s = Scratch.open()) {
                MemorySegment all = s.bytes(sbg_strike.BYTES * cap);
                int count = GameLibrary.check(WeatherAbi.sbg_sky_strikes(field.handle(), map.handle(),
                        relief == null ? MemorySegment.NULL : relief.handle(), from, to, x, z, range, all, cap));
                if (count <= cap) {
                    return IntStream.range(0, count).mapToObj(i -> {
                        long at = sbg_strike.BYTES * i;
                        return new Strike(sbg_strike.get_seconds(all, at), sbg_strike.get_x(all, at), sbg_strike.get_z(all, at), sbg_strike.get_seed(all, at));
                    }).toList();
                }
                cap = count;
            }
        }
    }
}
