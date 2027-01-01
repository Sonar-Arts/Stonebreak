package com.stonebreak.frozen;

import com.stonebreak.world.generation.ClimateLayout;
import com.stonebreak.world.generation.HeightCurveVersion;
import com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset;
import com.stonebreak.world.generation.StandardShapeVersion;
import com.stonebreak.world.generation.TerrainGeneratorType;
import com.stonebreak.world.generation.TerrainModelRef;
import com.stonebreak.world.generation.WorldFeatureVersion;
import com.stonebreak.world.weather.WeatherMode;
import com.stonebreak.world.weather.WeatherZone;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * How the values of a world's record were read and written until 2026-12-31, before libstonebreak did it (#480): from {@code WorldData},
 * {@code WeatherZone}, {@code WeatherMode}, {@code ClimateLayout}, {@code HeightCurveVersion}, {@code WorldFeatureVersion}, {@code StandardShapeVersion},
 * {@code TerrainGeneratorType} and {@code TerrainModelRef}. What the parity tests hold the C++ to. Never edit.
 */
final class FrozenWorldValues {

    private FrozenWorldValues() {
    }

    private static WeatherMode parseMode(String name) {
        if (name == null) return null;
        for (WeatherMode m : WeatherMode.values()) {
            if (m.name().equalsIgnoreCase(name.trim())) return m;
        }
        return null;
    }

    static WeatherMode weatherMode(String name) {
        WeatherMode mode = parseMode(name);
        return mode != null ? mode : WeatherMode.AUTO;
    }

    static String zonesText(List<WeatherZone> zones) {
        StringBuilder sb = new StringBuilder();
        for (WeatherZone z : zones) {
            if (!sb.isEmpty()) sb.append(';');
            sb.append(z.x()).append(',').append(z.z()).append(',').append(z.radius()).append(',').append(z.mode().name());
        }
        return sb.toString();
    }

    static List<WeatherZone> zones(String text) {
        if (text == null || text.isBlank()) return List.of();
        List<WeatherZone> out = new ArrayList<>();
        for (String entry : text.split(";")) {
            String[] f = entry.split(",");
            if (f.length != 4) continue;
            try {
                WeatherMode mode = parseMode(f[3]);
                if (mode == null || mode == WeatherMode.AUTO) continue;
                out.add(new WeatherZone(Double.parseDouble(f[0]), Double.parseDouble(f[1]),
                        Float.parseFloat(f[2]), mode));
            } catch (NumberFormatException ignored) {
                // a hand-edited entry; drop it
            }
        }
        return List.copyOf(out);
    }

    static TerrainGeneratorType generator(String name) {
        if (name != null) {
            for (TerrainGeneratorType type : TerrainGeneratorType.values()) {
                if (type.name().equalsIgnoreCase(name.trim())) {
                    return type;
                }
            }
        }
        return TerrainGeneratorType.DIFFUSION;
    }

    static TerrainScalePreset terrainScale(String name) {
        if (name != null) {
            for (TerrainScalePreset p : TerrainScalePreset.values()) {
                if (p.name().equalsIgnoreCase(name.trim())) {
                    return p;
                }
            }
        }
        return TerrainScalePreset.ONE_TO_FOUR;
    }

    static ClimateLayout climateLayout(String text) {
        if (text == null) {
            return ClimateLayout.BELTS;
        }
        String t = text.trim().toLowerCase(Locale.ROOT);
        for (ClimateLayout l : ClimateLayout.values()) {
            if (l.name().toLowerCase(Locale.ROOT).equals(t)) { // the service's spelling and the label are the same word
                return l;
            }
        }
        return ClimateLayout.BELTS;
    }

    static HeightCurveVersion heightCurve(String text, HeightCurveVersion fallback) {
        try {
            int number = Integer.parseInt(text.trim());
            for (HeightCurveVersion v : HeightCurveVersion.values()) {
                if (v.number() == number) return v;
            }
            return fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    static WorldFeatureVersion features(long number, WorldFeatureVersion fallback) {
        for (WorldFeatureVersion v : WorldFeatureVersion.values()) {
            if (v.number() == number) return v;
        }
        return fallback;
    }

    static StandardShapeVersion shape(long number, StandardShapeVersion fallback) {
        for (StandardShapeVersion v : StandardShapeVersion.values()) {
            if (v.number() == number) return v;
        }
        return fallback;
    }

    static TerrainModelRef model(String path, String contentId) {
        if (path == null || path.isBlank()) {
            return TerrainModelRef.LEGACY;
        }
        String p = path.trim().replace('\\', '/');
        if (p.isEmpty()) {
            throw new IllegalArgumentException("a terrain model needs a path");
        }
        return new TerrainModelRef(p, contentId == null ? "" : contentId.trim());
    }
}
