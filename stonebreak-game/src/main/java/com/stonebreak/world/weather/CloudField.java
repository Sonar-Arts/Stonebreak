package com.stonebreak.world.weather;

import com.stonebreak.world.generation.NoiseGenerator;

import java.util.List;

/**
 * The deterministic cloud field: every system that cares where clouds are (the
 * renderer, cloud shadows, rain, lightning) asks this. It is a pure function of
 * the world seed, a position and the weather clock, so the server only syncs the
 * clock and the {@link WeatherMode}, never cloud data, and every client agrees.
 *
 * <p>The field lives in <em>cloud space</em>: world space minus the wind drift.
 * Each {@link #CELL}-block cloud-space cell carries eight noise channels that
 * depend on neither the weather nor the time ({@link #raw}, {@link #rawLife});
 * {@link #sample} filters them smoothly between cells (as the GPU does) and
 * mixes them into the {@link Channels} of a moment, and {@link #resolve} turns
 * those into a {@link CloudColumn} under the current {@link WeatherBias}. The
 * renderer uploads the raw channels and does the rest on the GPU
 * ({@code cloud_field.glsl}), so neither changing weather nor passing time ever
 * re-uploads the maps — they only change uniforms.</p>
 *
 * <p>Clouds live and die where they drift ({@link Life}): each of the three
 * sizes of cloud noise is a pair of fields turned into each other over time, so
 * the pattern never repeats itself in step and yet, at every moment, has the
 * same statistics (which is what the weather is calibrated on).</p>
 */
public final class CloudField {

    /** Horizontal size of a cloud cell, in blocks. */
    public static final int CELL = 12;
    /** Vertical quantum of cloud bases and tops, in blocks. */
    public static final int VOXEL = 4;

    /** Wind drift, blocks per second of weather time. */
    public static final double WIND_X = 0.6;
    public static final double WIND_Z = 0.15;

    /**
     * Wind shear: wind strengthens with height, so a cloud's upper parts are carried downwind of its base and towers
     * lean. Blocks downwind per block above {@link #SHEAR_PIVOT_Y}; the drawn cloud at height y is the field shifted
     * that far (cloud_field.glsl {@code cloudLeanAt}). The field's 2D columns ({@link ClientWeather#columnAt},
     * {@code cloudColumnAt}) are the cloud at the pivot, so rain and its fog, which start at a cloud's base, stay
     * under the cloud drawn there: bases sit 24 blocks below the pivot at most (storms), 7 blocks of lean.
     */
    public static final float SHEAR = 0.3f;
    /** Altitude with no lean: the cumulus base. */
    public static final float SHEAR_PIVOT_Y = 176f;

    /** Unit wind direction, x component (render space XZ). */
    public static float windDirX() {
        return (float) (WIND_X / Math.hypot(WIND_X, WIND_Z));
    }

    /** Unit wind direction, z component. */
    public static float windDirZ() {
        return (float) (WIND_Z / Math.hypot(WIND_X, WIND_Z));
    }

    /** Coverage noise above this (at zero bias) starts to cloud. */
    static final float COVERAGE_THRESHOLD = 0.58f;
    /** How far the bias moves the threshold: bias -1 lifts it out of reach, +1 overcasts. */
    public static final float COVERAGE_BIAS_SPAN = 0.42f;
    /** Noise range over which a column fades from wisp to full density. */
    public static final float COVERAGE_EDGE = 0.14f;
    /** Noise range over which a cloud system gathers {@link #mass}. */
    public static final float DOME_RAMP = 0.55f;
    /**
     * Noise range over which a column grows to its full height, on a stable and
     * an unstable day. Wider than {@link #COVERAGE_EDGE}, so a cloud domes up
     * toward the middle of its noise blob instead of every full-density cell
     * reaching the same flat top. The height goes with the square of the ramp,
     * so on a stable day only a large cloud's core rises at all, while on an
     * unstable one most clouds heap up.
     */
    public static final float STABLE_BUILD_RAMP = 0.65f;
    public static final float UNSTABLE_BUILD_RAMP = 0.32f;
    /**
     * Wetness range past {@link CloudType#CUMULONIMBUS_MIN_WETNESS} over which a
     * storm grows from nimbostratus height to its full tower. Wetness is the
     * smooth large-scale channel, so towers come out broad, about as wide as
     * they are tall, instead of pillars over single cumulus blobs.
     */
    public static final float TOWER_RAMP = 0.12f;

    /**
     * The three sizes of cumulus noise: heaps some 400 blocks across, ordinary
     * clouds of 170, and puffs of 60. Mixed ({@link #sizeMix}) and thresholded
     * they give many small clouds and few large ones, like the observed power
     * law of cloud sizes (exponent about 1.7).
     */
    private static final float HEAP_SCALE = 1f / 34f;
    private static final float CLOUD_SCALE = 1f / 14f;
    private static final float PUFF_SCALE = 1f / 5f;
    /**
     * Seconds of weather time in which each size's pair of fields turns once
     * ({@link Life}). On a day of puffs a cloud stands 4 to 5 minutes, on an
     * ordinary one about 7, on a day of heaps about 10. No two are multiples of
     * each other, so the sky they make together does not come round again.
     */
    static final double HEAP_TURN_SECONDS = 1510.0;
    static final double CLOUD_TURN_SECONDS = 620.0;
    static final double PUFF_TURN_SECONDS = 340.0;
    /**
     * Shares of heaps, clouds and puffs in the cumulus noise of a stable, an
     * ordinary and an unstable day ({@link #sizeMix}).
     */
    private static final float[][] SIZES = {{0.10f, 0.50f, 0.75f}, {0.45f, 1.00f, 0.35f}, {1.00f, 0.50f, 0.25f}};
    /** Spread the mixed sizes are scaled to, against that of one: keeps the cover of a sky whatever its sizes. */
    private static final float SIZE_SPREAD = 0.85f;

    /** Height of the fair-weather clouds on the most stable and most unstable day, against {@link CloudType}'s. */
    public static final float STABLE_HEIGHT = 0.45f;
    public static final float UNSTABLE_HEIGHT = 1.5f;
    /**
     * How far the cloud base sits from {@link CloudType}'s, blocks: the lowest,
     * and the highest. Air has to rise farther to condense the drier it is, and
     * hot, unstable days are the dry ones ({@link #lift}).
     */
    public static final float LIFT_MIN = -12f;
    public static final float LIFT_MAX = 32f;
    /** Lift an unstable day adds over a stable one, and moist air takes off per unit of wetness bias. */
    public static final float LIFT_INSTABILITY = 44f;
    public static final float LIFT_WETNESS = 40f;
    /** Wetness bias of fair weather (CLOUDY's), at which moisture moves the base neither way. */
    public static final float LIFT_FAIR_WETNESS = -0.2f;
    /**
     * Mesoscale organisation, about two kilometres: clouds come in fields with
     * clear stretches between them instead of an even scatter.
     */
    private static final float ORGANISATION_SCALE = 1f / 160f;
    /** Share of the organisation in the coverage of an unorganised sky; the rest is cumulus. */
    public static final float ORGANISATION_WEIGHT = 0.5f;
    /**
     * Share of the organisation in the coverage of a fully organised system
     * ({@link #organised}): the cumulus noise only frays its edges, so the
     * clouds inside merge into one mass instead of a scatter of cells.
     * Applied only where it adds cover (see {@code coverage}).
     */
    public static final float ORGANISED_WEIGHT = 0.75f;
    /** Organisation channel over which a system goes from scattered cells to one mass. */
    public static final float ORGANISED_LO = 0.5f;
    public static final float ORGANISED_HI = 0.75f;
    /**
     * How far a fair-weather system organises, against a storm system's 1:
     * cumulus fields clump into broad masses, but only storms fuse into one
     * supercell.
     */
    public static final float FAIR_ORGANISATION = 0.25f;
    /** Coverage and wetness an organised storm gains: its merged core grows to full height. */
    public static final float ORGANISED_COVERAGE_LIFT = 0.12f;
    public static final float ORGANISED_WETNESS_LIFT = 0.1f;
    private static final float WETNESS_SCALE = 1f / 200f;
    /** Share of the cumulus noise in the wetness channel. */
    public static final float WETNESS_CELL_WEIGHT = 0.3f;
    /** Spreads the fractal noise (which clusters near 0) over most of [0, 1]. */
    private static final float NOISE_GAIN = 1.7f;

    /** AUTO weather periods, seconds of weather time. */
    private static final float AUTO_COVERAGE_PERIOD = 1500f;
    /**
     * Scale of AUTO weather systems, blocks: one system is a few kilometres
     * across, so the cloud view (about 5.5 km) often holds the edge of one.
     * Smaller and every view would be a patchwork, and clear or overcast skies
     * (whole views) would grow rare — CloudFieldTest's climatology pins it.
     */
    static final float REGION_BLOCKS = 8000f;
    private static final float AUTO_WETNESS_PERIOD = 2300f;
    /*
     * AUTO tuning, calibrated by CloudFieldTest against mid-latitude land
     * climatology: about a third of the time clear, a third broken, a third
     * overcast; rain over a point about 10% of the time, thunderstorms 1-2%.
     */
    private static final float AUTO_COVERAGE_MEAN = 0.3f;
    private static final float AUTO_COVERAGE_SWING = 5.0f;
    private static final float AUTO_WETNESS_MEAN = -0.39f;
    private static final float AUTO_WETNESS_FOLLOW = 0.35f;
    private static final float AUTO_WETNESS_SWING = 0.22f;
    /** Inversions come with slow high-pressure systems, so this wanders slowest of all. */
    private static final float AUTO_INVERSION_PERIOD = 2900f;
    private static final float AUTO_INVERSION_MEAN = 0.45f;
    private static final float AUTO_INVERSION_SWING = 4.0f;
    /** Coverage bias from which an inversion has cloud to cap, and wetness bias by which the air is too moist for one. */
    private static final float AUTO_INVERSION_CLOUDY = 0.1f;
    private static final float AUTO_INVERSION_MOIST = 0.1f;
    /** How far past the first, and short of the second, it takes to come in fully. */
    private static final float AUTO_INVERSION_RAMP = 0.25f;
    /**
     * The character of the days: instability wanders about its mode's middle at
     * the pace of a game day, in every mode, so two cloudy days are not alike.
     * An inversion's lid goes with stable air.
     */
    private static final float INSTABILITY_PERIOD = 4000f;
    private static final float INSTABILITY_SWING = 1.6f;
    private static final float INSTABILITY_CAPPED = 0.5f;

    private final NoiseGenerator coverage;
    private final NoiseGenerator organisation;
    private final NoiseGenerator wetness;
    private final NoiseGenerator climate;

    public CloudField(long worldSeed) {
        this.coverage = new NoiseGenerator(worldSeed ^ 0x434C4F5544L, 2, 0.5, 2.0);
        this.organisation = new NoiseGenerator(worldSeed ^ 0x4F5247L, 2, 0.5, 2.0);
        this.wetness = new NoiseGenerator(worldSeed ^ 0x5745545BL, 2, 0.5, 2.0);
        this.climate = new NoiseGenerator(worldSeed ^ 0x434C494DL, 2, 0.5, 2.0);
    }

    // --- Space -----------------------------------------------------------------

    public static double driftX(double weatherSeconds) {
        return WIND_X * weatherSeconds;
    }

    public static double driftZ(double weatherSeconds) {
        return WIND_Z * weatherSeconds;
    }

    /** The cloud-space cell above world column ({@code worldX}, {@code worldZ}). */
    public static int cellX(double worldX, double weatherSeconds) {
        return (int) Math.floor((worldX - driftX(weatherSeconds)) / CELL);
    }

    public static int cellZ(double worldZ, double weatherSeconds) {
        return (int) Math.floor((worldZ - driftZ(weatherSeconds)) / CELL);
    }

    // --- Raw channels ----------------------------------------------------------

    /**
     * The channels of a cloud field position at a moment, each 0..1. The cumulus
     * and the organisation are not yet mixed: {@link #resolve} does that by how
     * organised the system is, which depends on the weather.
     *
     * @param cumulus      individual clouds, of the sizes the day makes ({@link #sizeMix})
     * @param wetness      large-scale moisture: which type the clouds are
     * @param detail       gentle variation of the tops
     * @param organisation mesoscale organisation: smooth over kilometres, so
     *                     {@link #mass} never changes sharply between neighbours
     * @param cell         the stratocumulus cells ({@link CloudCells}), which only matter
     *                     under an {@link Inversion}. Not part of the cloud map: the cells
     *                     are finer than its grid
     */
    public record Channels(float cumulus, float wetness, float detail, float organisation, float cell) {}

    /**
     * How far each size's pair of fields has turned at a moment: the weights
     * (cos, sin) of its two fields. A sum with those weights of two independent
     * fields of equal spread keeps that spread at every angle, so clouds form
     * and dissolve everywhere all the time while the cover of the sky stays what
     * the weather makes it.
     */
    public record Life(float heapCos, float heapSin, float cloudCos, float cloudSin, float puffCos, float puffSin) {
        public static Life at(double weatherSeconds) {
            double h = angle(weatherSeconds, HEAP_TURN_SECONDS), c = angle(weatherSeconds, CLOUD_TURN_SECONDS),
                    p = angle(weatherSeconds, PUFF_TURN_SECONDS);
            return new Life((float) Math.cos(h), (float) Math.sin(h), (float) Math.cos(c), (float) Math.sin(c),
                    (float) Math.cos(p), (float) Math.sin(p));
        }

        private static double angle(double seconds, double turn) {
            return 2.0 * Math.PI * (seconds / turn - Math.floor(seconds / turn));
        }
    }

    /**
     * The first four noise channels of a cloud-space cell, quantised to bytes
     * and packed as {@code 0xAABBGGRR} (R and B = the pair of heap fields,
     * G = wetness, A = organisation; see {@link Channels}) — the exact bytes the
     * GPU map holds, so CPU and GPU resolve the same values.
     */
    public int raw(int cellX, int cellZ) {
        int h1 = toByte(coverage.noise(cellX * HEAP_SCALE + 311.7f, cellZ * HEAP_SCALE - 97.3f));
        int w = toByte(wetness.noise(cellX * WETNESS_SCALE, cellZ * WETNESS_SCALE));
        int h2 = toByte(coverage.noise(cellX * HEAP_SCALE - 643.1f, cellZ * HEAP_SCALE + 429.9f));
        int m = toByte(organisation.noise(cellX * ORGANISATION_SCALE, cellZ * ORGANISATION_SCALE));
        return h1 | (w << 8) | (h2 << 16) | (m << 24);
    }

    /** The other four, packed alike: R, G = the pair of cloud fields, B, A = the pair of puff fields. */
    public int rawLife(int cellX, int cellZ) {
        int c1 = toByte(coverage.noise(cellX * CLOUD_SCALE, cellZ * CLOUD_SCALE));
        int c2 = toByte(coverage.noise(cellX * CLOUD_SCALE + 523.3f, cellZ * CLOUD_SCALE + 871.9f));
        int p1 = toByte(coverage.noise(cellX * PUFF_SCALE - 157.9f, cellZ * PUFF_SCALE + 733.1f));
        int p2 = toByte(coverage.noise(cellX * PUFF_SCALE + 997.7f, cellZ * PUFF_SCALE - 389.3f));
        return c1 | (c2 << 8) | (p1 << 16) | (p2 << 24);
    }

    /**
     * Weights of the heap, cloud and puff noise on a day of {@code instability},
     * scaled so their mix spreads alike whatever the shares. Mirrored by
     * {@code cloudSizeMix} in cloud_field.glsl.
     */
    static float[] sizeMix(float instability) {
        float u = Math.clamp(instability, 0f, 1f) * 2f;
        float[] a = SIZES[u < 1f ? 0 : 1], b = SIZES[u < 1f ? 1 : 2];
        float f = u < 1f ? u : u - 1f;
        float h = a[0] + (b[0] - a[0]) * f, c = a[1] + (b[1] - a[1]) * f, p = a[2] + (b[2] - a[2]) * f;
        float k = SIZE_SPREAD / (float) Math.sqrt(h * h + c * c + p * p);
        return new float[]{h * k, c * k, p * k};
    }

    /** The shares of a stable, an ordinary and an unstable day, for the shaders. */
    public static float[] sizes(int day) {
        return SIZES[day].clone();
    }

    /** The size spread {@link #sizeMix} scales to, for the shaders. */
    public static float sizeSpread() {
        return SIZE_SPREAD;
    }

    /**
     * Mixes filtered raw channels (0..255) into the {@link Channels} of a moment.
     * Mirrored by {@code cloudRawAt} in cloud_field.glsl.
     */
    private static Channels mix(float h1, float w, float h2, float m, float c1, float c2, float p1, float p2,
                                float cell, Life life, float instability) {
        float heap = life.heapCos * (h1 / 255f - 0.5f) + life.heapSin * (h2 / 255f - 0.5f);
        float cloud = life.cloudCos * (c1 / 255f - 0.5f) + life.cloudSin * (c2 / 255f - 0.5f);
        float puff = life.puffCos * (p1 / 255f - 0.5f) + life.puffSin * (p2 / 255f - 0.5f);
        float[] k = sizeMix(instability);
        float cumulus = Math.clamp(0.5f + k[0] * heap + k[1] * cloud + k[2] * puff, 0f, 1f);
        return new Channels(cumulus, w / 255f, Math.clamp(0.5f + puff, 0f, 1f), m / 255f, cell);
    }

    /** The channels in the middle of a cloud-space cell at a moment, unfiltered. */
    public Channels channelsAt(int cellX, int cellZ, double weatherSeconds, float instability) {
        int a = raw(cellX, cellZ), b = rawLife(cellX, cellZ);
        return mix(a & 0xFF, (a >>> 8) & 0xFF, (a >>> 16) & 0xFF, (a >>> 24) & 0xFF,
                b & 0xFF, (b >>> 8) & 0xFF, (b >>> 16) & 0xFF, (b >>> 24) & 0xFF,
                CloudCells.sample((cellX + 0.5) * CELL, (cellZ + 0.5) * CELL), Life.at(weatherSeconds), instability);
    }

    /**
     * The channels at cloud-space position ({@code cloudX}, {@code cloudZ}),
     * blocks, at {@code weatherSeconds} on a day of {@code instability}, through
     * a cubic B-spline over the cells: smooth in value and slope, so nothing
     * follows the cell grid. Mirrored by {@code cloudRawAt} in cloud_field.glsl.
     * The stratocumulus cells come from {@link CloudCells} at the same position
     * ({@code cloudCellAt}).
     */
    public Channels sample(double cloudX, double cloudZ, double weatherSeconds, float instability) {
        double u = cloudX / CELL - 0.5, v = cloudZ / CELL - 0.5;
        long i0 = (long) Math.floor(u), j0 = (long) Math.floor(v);
        float[] wu = bspline((float) (u - i0)), wv = bspline((float) (v - j0));
        float[] sum = new float[8];
        for (int b = 0; b < 4; b++) {
            for (int a = 0; a < 4; a++) {
                float k = wu[a] * wv[b];
                int cx = (int) (i0 - 1 + a), cz = (int) (j0 - 1 + b);
                int raw = raw(cx, cz), life = rawLife(cx, cz);
                for (int c = 0; c < 4; c++) {
                    sum[c] += k * ((raw >>> (8 * c)) & 0xFF);
                    sum[4 + c] += k * ((life >>> (8 * c)) & 0xFF);
                }
            }
        }
        return mix(sum[0], sum[1], sum[2], sum[3], sum[4], sum[5], sum[6], sum[7],
                CloudCells.sample(cloudX, cloudZ), Life.at(weatherSeconds), instability);
    }

    /** Cubic B-spline weights of the four cells around fraction {@code f}. */
    private static float[] bspline(float f) {
        float f2 = f * f, f3 = f2 * f;
        return new float[]{
                (1f - 3f * f + 3f * f2 - f3) / 6f,
                (4f - 6f * f2 + 3f * f3) / 6f,
                (1f + 3f * f + 3f * f2 - 3f * f3) / 6f,
                f3 / 6f};
    }

    private static int toByte(float noise) {
        float v = 0.5f + 0.5f * noise * NOISE_GAIN;
        return Math.round(Math.clamp(v, 0f, 1f) * 255f);
    }

    // --- Resolution ------------------------------------------------------------

    /** Coverage noise at which a column starts to cloud under {@code bias}. */
    public static float coverageThreshold(WeatherBias bias) {
        return COVERAGE_THRESHOLD - COVERAGE_BIAS_SPAN * bias.coverage();
    }

    /**
     * How far the cloud base here sits from its type's, blocks: high in dry,
     * unstable air, low in moist, stable air. It reads only the weather, which
     * is smooth over kilometres, so no cloud slopes. Rain clouds never sink
     * below their own base. Mirrored by {@code cloudLift} in cloud_field.glsl.
     */
    public static float lift(WeatherBias bias) {
        return Math.clamp(LIFT_INSTABILITY * (bias.instability() - 0.5f)
                - LIFT_WETNESS * (bias.wetness() - LIFT_FAIR_WETNESS), LIFT_MIN, LIFT_MAX);
    }

    /** Height of the fair-weather clouds here against their type's. Mirrored by {@code cloudStature}. */
    public static float stature(WeatherBias bias) {
        return STABLE_HEIGHT + (UNSTABLE_HEIGHT - STABLE_HEIGHT) * Math.clamp(bias.instability(), 0f, 1f);
    }

    /**
     * How far the cloud system here has organised into one mass under
     * {@code bias}, 0..1. Where the organisation channel is high the clouds
     * merge: a fair-weather field clumps into broad cloud masses
     * ({@link #FAIR_ORGANISATION}), and a storm system fuses its towers into
     * one supercell. Elsewhere storms stay scattered cells. Reads only the
     * smooth channels, so a whole system organises together. Mirrored inside
     * {@code cloudResolve} in cloud_field.glsl.
     */
    public static float organised(Channels ch, WeatherBias bias) {
        return smoothstep(ORGANISED_LO, ORGANISED_HI, ch.organisation())
                * (FAIR_ORGANISATION + (1f - FAIR_ORGANISATION) * storminess(ch, bias));
    }

    /** How far the large-scale moisture here makes a storm system, 0..1: none below rain, full at storm. */
    private static float storminess(Channels ch, WeatherBias bias) {
        return smoothstep(CloudType.NIMBOSTRATUS_MIN_WETNESS, CloudType.CUMULONIMBUS_MIN_WETNESS,
                ch.wetness() + bias.wetness());
    }

    /**
     * How far the system here is an organised storm, 0..1: the share of
     * {@link #organised} that comes from storminess, which lifts its cover and
     * moisture so the merged core grows into one full tower.
     */
    private static float organisedStorm(Channels ch, WeatherBias bias) {
        return smoothstep(ORGANISED_LO, ORGANISED_HI, ch.organisation()) * storminess(ch, bias);
    }

    /**
     * Coverage noise of a system organised by {@code organised}, for cumulus
     * noise {@code cumulus}. Scattered cells lean on the cumulus; organising
     * leans on the smooth organisation instead, but only ever fills in: it
     * merges the clouds of a system into one mass and never clears a cloud the
     * cumulus already grew.
     */
    private static float coverage(float cumulus, float organisation, float organised) {
        float scattered = ORGANISATION_WEIGHT * organisation + (1f - ORGANISATION_WEIGHT) * cumulus;
        float merged = ORGANISED_WEIGHT * organisation + (1f - ORGANISED_WEIGHT) * cumulus;
        return scattered + organised * Math.max(0f, merged - scattered);
    }

    /**
     * Resolves channels under {@code bias}. Mirrored by {@code cloudResolve}
     * in {@code shaders/clouds/cloud_field.glsl} — change both together.
     */
    public static CloudColumn resolve(Channels ch, WeatherBias bias) {
        float org = organised(ch, bias);
        float storm = organisedStorm(ch, bias);
        float c = coverage(ch.cumulus(), ch.organisation(), org) + ORGANISED_COVERAGE_LIFT * storm;

        // The column's own wetness picks its type, and whether it rains.
        float wet = wetness(ch, bias, org, storm);

        float t = coverageThreshold(bias);
        // Under an inversion the cover fills in, and its open cells clear. Only the density
        // changes: how far a cloud has grown (below) is still what its own noise says.
        // Columns that rain stay out of the deck.
        float deck = Inversion.deck(bias, ch.wetness() + bias.wetness(), wet);
        float open = Inversion.openness(bias);
        float filled = Inversion.threshold(t, deck);
        float density = smoothstep(filled, filled + COVERAGE_EDGE, c) * Inversion.kept(ch.cell(), open, deck);
        if (density <= 0f) return CloudColumn.CLEAR;

        CloudType type = CloudType.forWetness(wet);
        // An inversion's lid caps a deck whose base is where it always is.
        float lift = lift(bias) * (1f - deck);
        if (type.precipitates) lift = Math.max(lift, 0f);
        float base = type.baseY + lift;
        float height = type.maxHeight;
        if (!type.precipitates) height *= stature(bias);
        if (type.storm) {
            float floor = CloudType.NIMBOSTRATUS.maxHeight;
            float min = CloudType.CUMULONIMBUS_MIN_WETNESS;
            height = floor + (height - floor) * smoothstep(min, min + TOWER_RAMP, wet);
        }
        float ramp = STABLE_BUILD_RAMP + (UNSTABLE_BUILD_RAMP - STABLE_BUILD_RAMP) * Math.clamp(bias.instability(), 0f, 1f);
        float dome = smoothstep(t, t + ramp, c);
        float build = dome * dome * (0.75f + 0.25f * ch.detail());
        float tall = Inversion.height(Math.min(height * build, CloudType.slabTop() - base), base, density, Inversion.lid(ch.cell(), open), deck);
        int voxels = Math.max(1, (int) Math.floor(tall / VOXEL + 0.5f));
        int baseY = Math.round(base / VOXEL) * VOXEL;
        return new CloudColumn(density, type, baseY, Math.min(baseY + voxels * VOXEL, CloudType.slabTop()), build, wet);
    }

    /**
     * A column's own wetness under {@code bias}: it picks the column's {@link CloudType}, and
     * so whether it rains. Mirrored by {@code cloudWetness} in cloud_field.glsl.
     */
    public static float wetness(Channels ch, WeatherBias bias) {
        return wetness(ch, bias, organised(ch, bias), organisedStorm(ch, bias));
    }

    /**
     * Scattered storms follow the cumulus blobs a little, so their towers rise as separate
     * cells out of a rain area; an organised system is one type throughout, and an organised
     * storm one tower.
     */
    private static float wetness(Channels ch, WeatherBias bias, float org, float storm) {
        float cellular = (1f - WETNESS_CELL_WEIGHT) * ch.wetness() + WETNESS_CELL_WEIGHT * ch.cumulus();
        return cellular + (ch.wetness() - cellular) * org + ORGANISED_WETNESS_LIFT * storm + bias.wetness();
    }

    /**
     * How much cloud the system here has clumped up under {@code bias}, 0..1:
     * the dome {@link #resolve} builds height from, for a cloud of average
     * cumulus noise in an unorganised system. It reads only the organisation,
     * so it is smooth over kilometres: a whole cloud mass decides together
     * whether it rides over a mountain, rather than its core going over while
     * its fringe is steered aside (that tore clouds apart). Organising is left
     * out on purpose: it changes faster across the sky than the steering may.
     * Mirrored by {@code cloudMass} in cloud_field.glsl.
     */
    public static float mass(Channels ch, WeatherBias bias) {
        float t = coverageThreshold(bias);
        // Cumulus noise averages 0.5.
        float c = coverage(0.5f, ch.organisation(), 0f);
        return smoothstep(t, t + DOME_RAMP, c);
    }

    /** Cloud-space X of world X at {@code weatherSeconds}. */
    public static double cloudX(double worldX, double weatherSeconds) {
        return worldX - driftX(weatherSeconds);
    }

    public static double cloudZ(double worldZ, double weatherSeconds) {
        return worldZ - driftZ(weatherSeconds);
    }

    /** The column above world position ({@code worldX}, {@code worldZ}), smoothly filtered, terrain aside. */
    public CloudColumn columnAt(double worldX, double worldZ, double weatherSeconds, WeatherBias bias) {
        return resolve(sample(cloudX(worldX, weatherSeconds), cloudZ(worldZ, weatherSeconds), weatherSeconds,
                bias.instability()), bias);
    }

    /**
     * The bias {@code mode} applies to world column ({@code worldX}, {@code worldZ})
     * at {@code weatherSeconds}. AUTO is regional: weather systems about
     * {@link #REGION_BLOCKS} across, fixed in cloud space so they ride the wind
     * with their clouds, that grow and fade over time. Deterministic, so every
     * client agrees without extra sync.
     */
    public WeatherBias bias(WeatherMode mode, double worldX, double worldZ, double weatherSeconds) {
        WeatherBias bias = mode == WeatherMode.AUTO ? autoBias(worldX, worldZ, weatherSeconds) : mode.fixedBias();
        return Inversion.force(new WeatherBias(bias.coverage(), bias.wetness(), bias.inversion(),
                instability(bias, worldX, worldZ, weatherSeconds)), Inversion.FORCED);
    }

    /** The character of the day here: wanders about {@code bias}'s own instability. */
    private float instability(WeatherBias bias, double worldX, double worldZ, double weatherSeconds) {
        float rx = (float) ((worldX - driftX(weatherSeconds)) / REGION_BLOCKS);
        float rz = (float) ((worldZ - driftZ(weatherSeconds)) / REGION_BLOCKS);
        float free = Math.clamp(bias.instability() + INSTABILITY_SWING
                * climate.noise3D(rx + 57.43f, rz + 83.19f, (float) (weatherSeconds / INSTABILITY_PERIOD)), 0f, 1f);
        return free * (1f - INSTABILITY_CAPPED * smoothstep(Inversion.ONSET, Inversion.FULL, bias.inversion()));
    }

    private WeatherBias autoBias(double worldX, double worldZ, double weatherSeconds) {
        float rx = (float) ((worldX - driftX(weatherSeconds)) / REGION_BLOCKS);
        float rz = (float) ((worldZ - driftZ(weatherSeconds)) / REGION_BLOCKS);
        float tc = (float) (weatherSeconds / AUTO_COVERAGE_PERIOD);
        float tw = (float) (weatherSeconds / AUTO_WETNESS_PERIOD);
        // Fractional offsets keep the axes off the simplex lattice planes, where
        // the noise is muted (a line through one swung half as far).
        float cov = Math.clamp(AUTO_COVERAGE_MEAN + AUTO_COVERAGE_SWING * climate.noise3D(rx + 0.31f, rz + 0.67f, tc), -1f, 1f);
        // Rain comes with cloud: the wetter systems are the overcast ones.
        float wet = Math.clamp(AUTO_WETNESS_MEAN + AUTO_WETNESS_FOLLOW * cov
                + AUTO_WETNESS_SWING * climate.noise3D(rz + 41.9f, tw, rx + 0.53f), -0.5f, 0.5f);
        return new WeatherBias(cov, wet, autoInversion(cov, wet, rx, rz, weatherSeconds));
    }

    /**
     * AUTO's inversion: it wanders on its own, as the other channels do, but only counts
     * where there is already cloud for it to cap and the air is too dry for convection to
     * break it. A clear sky therefore stays clear, and rain and storms keep their own
     * frequency (both calibrated; see above). Elsewhere it costs nothing.
     */
    private float autoInversion(float coverage, float wetness, float rx, float rz, double weatherSeconds) {
        float capped = smoothstep(AUTO_INVERSION_CLOUDY, AUTO_INVERSION_CLOUDY + AUTO_INVERSION_RAMP, coverage)
                * (1f - smoothstep(AUTO_INVERSION_MOIST - AUTO_INVERSION_RAMP, AUTO_INVERSION_MOIST, wetness));
        if (capped <= 0f) return 0f;
        float ti = (float) (weatherSeconds / AUTO_INVERSION_PERIOD);
        return capped * Math.clamp(AUTO_INVERSION_MEAN
                + AUTO_INVERSION_SWING * climate.noise3D(rx + 23.71f, rz + 11.37f, ti), 0f, 1f);
    }

    /**
     * The weather at a world column: the world's {@code mode}, with each zone
     * that reaches it blended over on top.
     */
    public WeatherBias bias(WeatherMode mode, List<WeatherZone> zones,
                            double worldX, double worldZ, double weatherSeconds) {
        WeatherBias b = bias(mode, worldX, worldZ, weatherSeconds);
        for (WeatherZone zone : zones) {
            float w = zone.weight(worldX, worldZ);
            if (w >= 1f) b = bias(zone.mode(), worldX, worldZ, weatherSeconds);
            else if (w > 0f) b = b.lerp(bias(zone.mode(), worldX, worldZ, weatherSeconds), w);
        }
        return b;
    }

    public static float smoothstep(float e0, float e1, float x) {
        float t = Math.clamp((x - e0) / (e1 - e0), 0f, 1f);
        return t * t * (3f - 2f * t);
    }
}
