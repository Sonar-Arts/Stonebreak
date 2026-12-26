package com.stonebreak.world.weather;

/**
 * What a temperature inversion does to the low clouds. Under high pressure the air sinks and
 * warms, and leaves a lid of warm air over the cool air below. Cloud rises to the lid and
 * can go no higher, so it spreads out beneath it into stratocumulus: an overcast with a
 * level, lumpy top. From a mountain it looks like a sea of cloud.
 *
 * <p>It is not a cloud type of its own, but changes the types there are. {@link WeatherBias#inversion()}
 * says how strong the lid is, and above {@link #ONSET} three things happen. The cover fills in
 * ({@link #threshold}). Every column's top goes to the lid ({@link #height}), raised and lowered
 * a little by the {@link CloudCells}. And the vertical profile stays full up to a flat top
 * (cloud_shape.glsl). Columns moist enough to rain are left alone: their convection breaks
 * through the lid. That goes for each column by its own wetness, the one that picks its
 * {@link CloudType}, as well as for the large-scale moisture around it ({@link #deck}).</p>
 *
 * <p>The cells are closed, an unbroken deck, while the lid is strong. Under a weaker lid with
 * less cloud about they open up: their hearts clear and leave rings of cloud around the
 * holes ({@link #openness}).</p>
 *
 * <p>Mirrored by the {@code cloudInversion...} functions in cloud_field.glsl. Change both
 * together. The shader reads every number here as a uniform (see {@code CloudUniforms}).</p>
 */
public final class Inversion {

    /**
     * Altitude of the lid: no capped column's top is above it. A multiple of
     * {@link CloudField#VOXEL}, so snapping a top to voxels cannot lift it through the lid.
     */
    public static final int CAP_Y = 208;
    /** How far below the lid the tops sink where cells meet, blocks. */
    public static final float RELIEF = 12f;
    /**
     * Inversion from which the deck starts to form, and is fully formed. The start lies above
     * every fixed {@link WeatherMode}, so only AUTO weather makes a deck and the others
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
    public static final float BROKEN = CloudType.NIMBOSTRATUS_MIN_WETNESS;
    /**
     * Coverage noise at which a fully formed deck starts to cloud. Low enough that even the
     * noise's lowest values (0) reach full density: the deck has no gaps but its open cells.
     */
    public static final float DECK_THRESHOLD = -CloudField.COVERAGE_EDGE;
    /**
     * How high a capped column stands at its thinnest edge, as a share of its full height: a
     * rounded shoulder. High enough that no rim is thinner than cloud is ever drawn
     * ({@code MIN_THICKNESS} in cloud_shape.glsl), or the drawn top would stand above this one.
     */
    public static final float EDGE_RISE = 0.6f;
    /** Inversion over which the cells go from able to open to always closed. */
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

    /** {@code bias}, with its inversion replaced by {@code forced} unless that is NaN. */
    static WeatherBias force(WeatherBias bias, float forced) {
        return Float.isNaN(forced) ? bias : new WeatherBias(bias.coverage(), bias.wetness(), forced, bias.instability());
    }

    /**
     * How far the deck has formed here, 0..1. Mirrored by {@code cloudInversionDeck}.
     */
    public static float deck(CloudField.Channels ch, WeatherBias bias) {
        if (bias.inversion() <= ONSET) return 0f;
        return deck(bias, ch.wetness() + bias.wetness(), CloudField.wetness(ch, bias));
    }

    /**
     * The deck under {@code bias}, for large-scale {@code moisture} and a column of wetness
     * {@code wet} ({@link CloudField#wetness(CloudField.Channels, WeatherBias)}). The large-scale moisture is smooth, so a whole
     * deck forms and breaks up together; the column's own wetness keeps every column that
     * rains ({@link #BROKEN} is where rain starts) out of the deck altogether, so the deck
     * never adds cover to rain or caps it.
     */
    static float deck(WeatherBias bias, float moisture, float wet) {
        if (bias.inversion() <= ONSET) return 0f;
        return CloudField.smoothstep(ONSET, FULL, bias.inversion())
                * (1f - CloudField.smoothstep(DRY, BROKEN, Math.max(moisture, wet)));
    }

    /** How open the deck's cells are: 0 closed, 1 open. Mirrored by {@code cloudInversionOpen}. */
    public static float openness(WeatherBias bias) {
        return (1f - CloudField.smoothstep(CLOSED_LO, CLOSED_HI, bias.inversion()))
                * (1f - CloudField.smoothstep(OPEN_COVERAGE_LO, OPEN_COVERAGE_HI, bias.coverage()));
    }

    /** The coverage noise at which cloud starts, filled in by the deck. Mirrored inside {@code cloudResolve}. */
    static float threshold(float threshold, float deck) {
        return threshold + (Math.min(threshold, DECK_THRESHOLD) - threshold) * deck;
    }

    /** Share of its density a column keeps at cell noise {@code cell}. Mirrored inside {@code cloudResolve}. */
    static float kept(float cell, float open, float deck) {
        return 1f - deck * open * CloudField.smoothstep(HOLE_LO, HOLE_HI, cell);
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
    static float height(float natural, float baseY, float density, float lid, float deck) {
        float capped = (lid - baseY) * (EDGE_RISE + (1f - EDGE_RISE) * density);
        return natural + (capped - natural) * deck;
    }
}
