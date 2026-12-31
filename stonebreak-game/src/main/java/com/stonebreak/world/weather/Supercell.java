package com.stonebreak.world.weather;

import java.util.ArrayList;
import java.util.List;

/**
 * A supercell called up by {@code /weather supercell}. Everything about it follows from its seed and its birth
 * ({@code Summon} in native/src/weather/cloud_state.hpp); those that the weather makes by itself need no record.
 *
 * @param born weather seconds at its birth
 * @param x    world place at its birth, from where it rides the wind
 * @param seed draws its shape: the same seed makes the same storm
 */
public record Supercell(double born, double x, double z, long seed) {

    /** Seconds it lives ({@code SUMMON_LIFE} in storms.cpp). */
    static final double LIFE_SECONDS = 2400;
    /** How old one is when it is called up: grown, with most of its life ahead. */
    private static final double SUMMONED_AT = 0.42 * LIFE_SECONDS;
    /** Blocks from the player it is called up at, near enough to be seen at the usual view distances, and how far aside of the wind that brings it, radians. */
    private static final double DISTANCE = 800, ASIDE = 1.1;

    /** One that stands grown upwind of a place now, and passes it by. */
    public static Supercell near(double worldX, double worldZ, double seconds, long seed) {
        NativeWeather.Layout layout = NativeWeather.LAYOUT;
        double from = Math.atan2(-layout.windZ(), -layout.windX()) + ASIDE;
        double born = seconds - SUMMONED_AT;
        return new Supercell(born, worldX + DISTANCE * Math.cos(from) - layout.windX() * SUMMONED_AT,
                worldZ + DISTANCE * Math.sin(from) - layout.windZ() * SUMMONED_AT, seed);
    }

    boolean isOver(double seconds) {
        return seconds >= born + LIFE_SECONDS;
    }

    /** Whether it now stands in {@code zone}. */
    boolean isIn(WeatherZone zone, double seconds) {
        return zone.covers(x + NativeWeather.LAYOUT.windX() * (seconds - born), z + NativeWeather.LAYOUT.windZ() * (seconds - born));
    }

    /** As one save-file string, {@code "born,x,z,seed;..."}; see {@link #parseAll}. */
    public static String formatAll(List<Supercell> storms) {
        StringBuilder sb = new StringBuilder();
        for (Supercell s : storms) {
            if (!sb.isEmpty()) sb.append(';');
            sb.append(s.born).append(',').append(s.x).append(',').append(s.z).append(',').append(s.seed);
        }
        return sb.toString();
    }

    /** Reads {@link #formatAll}'s string; null, blank and malformed entries give no storm. */
    public static List<Supercell> parseAll(String text) {
        if (text == null || text.isBlank()) return List.of();
        List<Supercell> out = new ArrayList<>();
        for (String entry : text.split(";")) {
            String[] f = entry.split(",");
            if (f.length != 4) continue;
            try {
                out.add(new Supercell(Double.parseDouble(f[0]), Double.parseDouble(f[1]), Double.parseDouble(f[2]),
                        Long.parseLong(f[3].trim())));
            } catch (NumberFormatException ignored) {
                // a hand-edited entry; drop it
            }
        }
        return List.copyOf(out);
    }
}
