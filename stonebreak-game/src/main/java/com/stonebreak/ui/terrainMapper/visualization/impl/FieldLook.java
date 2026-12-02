package com.stonebreak.ui.terrainMapper.visualization.impl;

import com.stonebreak.ui.terrainMapper.visualization.NoiseVisualizer;

import java.util.function.DoubleUnaryOperator;

/**
 * How a Standard shape or climate field reads on the mapper: its label, its range, its colours and its readout. The
 * values come from the native generator's columns (the Standard preview wraps a look around a
 * {@link com.stonebreak.ui.terrainMapper.visualization.PreviewChannel}); a look never samples anything itself.
 */
public final class FieldLook implements NoiseVisualizer {

    /** Colour of a normalised value in [0, 1]. */
    @FunctionalInterface
    public interface Ramp {
        int color(float t);
    }

    private final String name;
    private final DoubleUnaryOperator normalize;
    private final Ramp ramp;
    private final String format;

    private FieldLook(String name, DoubleUnaryOperator normalize, Ramp ramp, String format) {
        this.name = name;
        this.normalize = normalize;
        this.ramp = ramp;
        this.format = format;
    }

    /**
     * Continentalness: the continent field the coast rule reads, 0 at the coast rule's midpoint. Sea below (blue,
     * deepening toward the ocean basins), land above (green, then tan far inland), the coast a sharp step.
     */
    public static FieldLook continentalness() {
        return new FieldLook("Continentalness",
                v -> 0.5 + 0.5 * clamp(v / (v < 0.0 ? CONTINENT_SEA_SPAN : CONTINENT_LAND_SPAN), -1.0, 1.0),
                FieldLook::continentColor, "%.3f (0 = coast)");
    }

    /** Erosion: how worn the ground is, 1 - the shape's ruggedness (1 = flat, eroded ground and the sea floor). */
    public static FieldLook erosion() {
        return new FieldLook("Erosion", v -> 1.0 - clamp(v, 0.0, 1.0), FieldLook::grey, "ruggedness %.3f");
    }

    /** Peaks & Valleys: the mountain-range body (along-chain strength x range core), 0..1. */
    public static FieldLook peaksValleys() {
        return new FieldLook("Peaks & Valleys", v -> clamp(v, 0.0, 1.0), FieldLook::grey, "range body %.3f");
    }

    /** Temperature in [0, 1] as the biome selector sees it (altitude chill included): blue - white - red. */
    public static FieldLook temperature() {
        return new FieldLook("Temperature", v -> clamp(v, 0.0, 1.0), FieldLook::temperatureColor, "%.3f");
    }

    /** Moisture in [0, 1] as the biome selector sees it: dry tan to wet blue. */
    public static FieldLook moisture() {
        return new FieldLook("Moisture", v -> clamp(v, 0.0, 1.0), FieldLook::moistureColor, "%.3f");
    }

    /**
     * Continentalness at the ends of the ramp, each side of the coast: shape 3's field runs about -1.6 in the deepest
     * ocean basins to +0.85 far inland (p1 / p99 over +-120k blocks, 2026-12-02), so the two halves get their own span.
     */
    static final double CONTINENT_SEA_SPAN = 1.6, CONTINENT_LAND_SPAN = 0.9;

    @Override public String displayName() { return name; }

    /** Looks never sample: the preview reads their channel from the native columns. */
    @Override
    public float sample(int worldX, int worldZ) {
        throw new UnsupportedOperationException(name + " is drawn from the native preview columns");
    }

    @Override
    public float normalize(float raw) {
        return Float.isNaN(raw) ? 0f : (float) normalize.applyAsDouble(raw);
    }

    @Override
    public int colorFor(float normalized) {
        return ramp.color(Math.max(0f, Math.min(1f, normalized)));
    }

    @Override
    public String formatValue(float raw) {
        return String.format(format, raw);
    }

    static int continentColor(float t) {
        if (t < 0.5f) {
            float k = t * 2f;   // 0 = deepest basin, 1 = the coast
            return rgb(Math.round(10f + 70f * k), Math.round(30f + 120f * k), Math.round(90f + 130f * k));
        }
        float k = (t - 0.5f) * 2f;   // 0 = the coast, 1 = deep inland
        return rgb(Math.round(60f + 150f * k), Math.round(150f + 30f * k), Math.round(60f + 60f * k));
    }

    static int grey(float t) {
        int v = Math.round(t * 255f);
        return rgb(v, v, v);
    }

    static int temperatureColor(float t) {
        // Warm to cold: blue -> white -> red, so hot zones pop against frozen ones.
        if (t < 0.5f) {
            float k = t * 2f;
            return rgb(Math.round(80f + 175f * k), Math.round(130f + 125f * k), Math.round(230f - 30f * k));
        }
        float k = (t - 0.5f) * 2f;
        return rgb(255, Math.round(255f - 140f * k), Math.round(200f - 180f * k));
    }

    static int moistureColor(float t) {
        return rgb(Math.round(200f - 170f * t), Math.round(170f - 40f * t), Math.round(110f + 145f * t));
    }

    private static int rgb(int r, int g, int b) {
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
