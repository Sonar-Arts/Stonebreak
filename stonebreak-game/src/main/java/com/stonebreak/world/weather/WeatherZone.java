package com.stonebreak.world.weather;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.WeatherAbi;
import com.stonebreak.abi.WeatherAbi.sbg_weather_zone;

import java.lang.foreign.MemorySegment;
import java.util.List;
import java.util.stream.IntStream;

/**
 * A region of the world held at a fixed {@link WeatherMode} by {@code /weather}:
 * a disc fixed in world space (the weather there does not blow away), whose
 * edge fades into the weather around it.
 *
 * @param x      world centre
 * @param z      world centre
 * @param radius blocks to the outer edge of the fade
 * @param mode   the weather inside; never {@link WeatherMode#AUTO}
 */
public record WeatherZone(double x, double z, float radius, WeatherMode mode) {

    /** Radius a zone placed by {@code /weather <mode>} gets, blocks. */
    public static final float DEFAULT_RADIUS = WeatherAbi.SBG_ZONE_RADIUS;

    /** Share of the radius the zone fades out over (ZONE_EDGE in native/src/weather/cloud_field.cpp). */
    static final float EDGE_FRACTION = 1f / 3f;

    /** How much of this zone's weather a world column sees: 1 inside, 0 outside, smooth between. */
    public float weight(double worldX, double worldZ) {
        double dx = worldX - x, dz = worldZ - z;
        float inner = radius * (1f - EDGE_FRACTION);
        float t = Math.clamp(((float) Math.sqrt(dx * dx + dz * dz) - inner) / (radius - inner), 0f, 1f);
        return 1f - t * t * (3f - 2f * t);
    }

    /** Whether ({@code worldX}, {@code worldZ}) feels this zone at all. */
    public boolean covers(double worldX, double worldZ) {
        return weight(worldX, worldZ) > 0f;
    }

    /** The {@code sbg_weather_zone}s of {@code zones}. */
    static MemorySegment in(Scratch s, List<WeatherZone> zones) {
        MemorySegment all = s.bytes(sbg_weather_zone.BYTES * zones.size());
        for (int i = 0; i < zones.size(); i++) {
            WeatherZone zone = zones.get(i);
            long at = sbg_weather_zone.BYTES * i;
            sbg_weather_zone.set_x(all, at, zone.x);
            sbg_weather_zone.set_z(all, at, zone.z);
            sbg_weather_zone.set_radius(all, at, zone.radius);
            sbg_weather_zone.set_mode(all, at, zone.mode.ordinal());
        }
        return all;
    }

    /** A call that writes at most {@code cap} zones and returns how many there are. */
    @FunctionalInterface
    interface ZonesCall {
        int run(MemorySegment out, int cap);
    }

    static List<WeatherZone> from(Scratch s, ZonesCall call) {
        int cap = WeatherState.MAX_ZONES;
        while (true) {
            MemorySegment all = s.bytes(sbg_weather_zone.BYTES * cap);
            int count = GameLibrary.check(call.run(all, cap));
            if (count <= cap) {
                return IntStream.range(0, count).mapToObj(i -> {
                    long at = sbg_weather_zone.BYTES * i;
                    return new WeatherZone(sbg_weather_zone.get_x(all, at), sbg_weather_zone.get_z(all, at), sbg_weather_zone.get_radius(all, at),
                            WeatherMode.byId(sbg_weather_zone.get_mode(all, at)));
                }).toList();
            }
            cap = count;
        }
    }

    /** Zones as one save-file string, {@code "x,z,radius,MODE;..."}; see {@link #parseAll}. */
    public static String formatAll(List<WeatherZone> zones) {
        try (Scratch s = Scratch.open()) {
            MemorySegment all = in(s, zones);
            return s.text((out, cap) -> WeatherAbi.sbg_zones_text(all, zones.size(), out, cap));
        }
    }

    /** Reads {@link #formatAll}'s string; null, blank and malformed entries give no zone. */
    public static List<WeatherZone> parseAll(String text) {
        try (Scratch s = Scratch.open()) {
            MemorySegment line = s.of(text);
            return from(s, (out, cap) -> WeatherAbi.sbg_zones_parse(line, out, cap));
        }
    }
}
