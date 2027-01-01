package com.stonebreak.frozen;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 */
public final class FrozenInversion {

    /**
     * Altitude of the lid: no capped column's top is above it. A multiple of
     * {@link FrozenCloudField#VOXEL}, so snapping a top to voxels cannot lift it through the lid.
     */
    public static final int CAP_Y = 208;
    /** How far below the lid the tops sink where cells meet, blocks. */
    public static final float RELIEF = 12f;
    /**
     * FrozenInversion from which the deck starts to form, and is fully formed. The start lies above
     * every fixed {@link FrozenWeatherMode}, so only AUTO weather makes a deck and the others
     * look as they always have.
     */
    public static final float ONSET = 0.5f;
    public static final float FULL = 0.7f;
    /**
     * Moisture over which convection breaks the lid: whole below the first, gone by the
     * second, where rain starts. Read against the large-scale moisture and the column's own
     * wetness, whichever is wetter.
     */
    public static final float DRY = 0.5f;
    public static final float BROKEN = FrozenCloudType.NIMBOSTRATUS_MIN_WETNESS;
    /**
     * Coverage noise at which a fully formed deck starts to cloud. Low enough that even the
     * noise's lowest values (0) reach full density: the deck has no gaps but its open cells.
     */
    public static final float DECK_THRESHOLD = -FrozenCloudField.COVERAGE_EDGE;
    /**
     * How high a capped column stands at its thinnest edge, as a share of its full height: a
     * rounded shoulder. High enough that no rim is thinner than cloud is ever drawn
     * ({@code MIN_THICKNESS} in cloud_shape.glsl), or the drawn top would stand above this one.
     */
    public static final float EDGE_RISE = 0.6f;
    /** FrozenInversion over which the cells go from able to open to always closed. */
    public static final float CLOSED_LO = 0.8f;
    public static final float CLOSED_HI = 0.9f;
    /** Coverage bias below which the cells are open, and above which they are closed, under a lid weak enough to let them. */
    public static final float OPEN_COVERAGE_LO = 0.4f;
    public static final float OPEN_COVERAGE_HI = 0.9f;
    /** Cell noise over which an open cell goes from its ring of cloud to its clear heart. */
    public static final float HOLE_LO = 0.65f;
    public static final float HOLE_HI = 0.9f;

    /**
     * Dev switch for captures: {@code -Dstonebreak.weather.inversion=<0..1>} holds the
     * inversion at that strength everywhere, in every weather mode (about 1 for closed
     * cells, 0.75 for open). NaN, the default, leaves the weather to decide.
     */
    public static final float FORCED = forced(System.getProperty("stonebreak.weather.inversion"));

    private FrozenInversion() {}

    public static float forced(String property) {
        if (property == null || property.isBlank()) return Float.NaN;
        try {
            return Math.clamp(Float.parseFloat(property.trim()), 0f, 1f);
        } catch (NumberFormatException e) {
            return Float.NaN;
        }
    }

    /** {@code bias}, with its inversion replaced by {@code forced} unless that is NaN. */
    public static FrozenWeatherBias force(FrozenWeatherBias bias, float forced) {
        return Float.isNaN(forced) ? bias : new FrozenWeatherBias(bias.coverage(), bias.wetness(), forced, bias.instability());
    }

    /**
     * How far the deck has formed here, 0..1. Mirrored by {@code cloudInversionDeck}.
     */
    public static float deck(FrozenCloudField.Channels ch, FrozenWeatherBias bias) {
        if (bias.inversion() <= ONSET) return 0f;
        return deck(bias, ch.wetness() + bias.wetness(), FrozenCloudField.wetness(ch, bias));
    }

    /**
     * The deck under {@code bias}, for large-scale {@code moisture} and a column of wetness
     * {@code wet} ({@link FrozenCloudField#wetness(FrozenCloudField.Channels, FrozenWeatherBias)}). The large-scale moisture is smooth, so a whole
     * deck forms and breaks up together; the column's own wetness keeps every column that
     * rains ({@link #BROKEN} is where rain starts) out of the deck altogether, so the deck
     * never adds cover to rain or caps it.
     */
    public static float deck(FrozenWeatherBias bias, float moisture, float wet) {
        if (bias.inversion() <= ONSET) return 0f;
        return FrozenCloudField.smoothstep(ONSET, FULL, bias.inversion())
                * (1f - FrozenCloudField.smoothstep(DRY, BROKEN, Math.max(moisture, wet)));
    }

    /** How open the deck's cells are: 0 closed, 1 open. Mirrored by {@code cloudInversionOpen}. */
    public static float openness(FrozenWeatherBias bias) {
        return (1f - FrozenCloudField.smoothstep(CLOSED_LO, CLOSED_HI, bias.inversion()))
                * (1f - FrozenCloudField.smoothstep(OPEN_COVERAGE_LO, OPEN_COVERAGE_HI, bias.coverage()));
    }

    /** The coverage noise at which cloud starts, filled in by the deck. Mirrored inside {@code cloudResolve}. */
    public static float threshold(float threshold, float deck) {
        return threshold + (Math.min(threshold, DECK_THRESHOLD) - threshold) * deck;
    }

    /** Share of its density a column keeps at cell noise {@code cell}. Mirrored inside {@code cloudResolve}. */
    public static float kept(float cell, float open, float deck) {
        return 1f - deck * open * FrozenCloudField.smoothstep(HOLE_LO, HOLE_HI, cell);
    }

    /**
     * Altitude of the deck's top: highest over the hearts of closed cells, and over the
     * rings of open ones, where the air rises. Mirrored by {@code cloudInversionLid}.
     */
    public static float lid(float cell, float open) {
        float lump = cell + (1f - 2f * cell) * open;
        return CAP_Y - RELIEF * (1f - lump);
    }

    /**
     * A column's height above {@code baseY}, from its {@code natural} height to the deck's.
     * Mirrored inside {@code cloudResolve}, and by {@code cloudSiteAt} in
     * cloud_shape.glsl for the cloud as drawn.
     */
    public static float height(float natural, float baseY, float density, float lid, float deck) {
        float capped = (lid - baseY) * (EDGE_RISE + (1f - EDGE_RISE) * density);
        return natural + (capped - natural) * deck;
    }
}
