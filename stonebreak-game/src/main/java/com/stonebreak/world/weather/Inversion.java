package com.stonebreak.world.weather;

import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.WeatherAbi;

/**
 * What a temperature inversion does to the low clouds. Under high pressure the air sinks and
 * warms, and leaves a lid of warm air over the cool air below. Cloud rises to the lid and
 * can go no higher, so it spreads out beneath it into stratocumulus: an overcast with a
 * level, lumpy top. Columns moist enough to rain break through, and under a weaker lid the cells open up. The rules are libstonebreak's
 * ({@code stonebreak/weather.h} says what each number does); these are the numbers for the {@code cloudInversion...} functions in cloud_field.glsl.
 */
public final class Inversion {

    /** Altitude of the lid: no capped column's top is above it. */
    public static final int CAP_Y = WeatherAbi.SBG_INVERSION_CAP_Y;
    public static final float RELIEF = WeatherAbi.SBG_INVERSION_RELIEF;
    /** Inversion from which the deck starts to form, and is fully formed. Only AUTO weather gets there. */
    public static final float ONSET = WeatherAbi.SBG_INVERSION_ONSET;
    public static final float FULL = WeatherAbi.SBG_INVERSION_FULL;
    public static final float DRY = WeatherAbi.SBG_INVERSION_DRY;
    public static final float BROKEN = WeatherAbi.SBG_INVERSION_BROKEN;
    public static final float DECK_THRESHOLD = WeatherAbi.SBG_INVERSION_THRESHOLD;
    public static final float EDGE_RISE = WeatherAbi.SBG_INVERSION_EDGE_RISE;
    public static final float CLOSED_LO = WeatherAbi.SBG_INVERSION_CLOSED_FROM;
    public static final float CLOSED_HI = WeatherAbi.SBG_INVERSION_CLOSED_TO;
    public static final float OPEN_COVERAGE_LO = WeatherAbi.SBG_INVERSION_OPEN_COVERAGE;
    public static final float OPEN_COVERAGE_HI = WeatherAbi.SBG_INVERSION_CLOSED_COVERAGE;
    public static final float HOLE_LO = WeatherAbi.SBG_INVERSION_HOLE_FROM;
    public static final float HOLE_HI = WeatherAbi.SBG_INVERSION_HOLE_TO;

    /**
     * Dev switch for captures: {@code -Dstonebreak.weather.inversion=<0..1>} holds the
     * inversion at that strength everywhere, in every weather mode (about 1 for closed
     * cells, 0.75 for open). NaN, the default, leaves the weather to decide.
     */
    static final float FORCED = forced(System.getProperty("stonebreak.weather.inversion"));

    private Inversion() {}

    static float forced(String property) {
        if (property == null || property.isBlank()) return Float.NaN;
        try {
            return Math.clamp(Float.parseFloat(property.trim()), 0f, 1f);
        } catch (NumberFormatException e) {
            return Float.NaN;
        }
    }

    /** How far the deck has formed here, 0..1. */
    static float deck(CloudField.Channels ch, WeatherBias bias) {
        try (Scratch s = Scratch.open()) {
            return WeatherAbi.sbg_inversion_deck(ch.in(s), bias.in(s));
        }
    }
}
