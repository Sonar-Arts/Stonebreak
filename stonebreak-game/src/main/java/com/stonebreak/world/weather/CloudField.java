package com.stonebreak.world.weather;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.WeatherAbi;
import com.stonebreak.abi.WeatherAbi.sbg_bias;
import com.stonebreak.abi.WeatherAbi.sbg_cloud_channels;
import com.stonebreak.abi.WeatherAbi.sbg_cloud_column;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.List;

/**
 * The deterministic cloud field: every system that cares where clouds are (the
 * renderer, cloud shadows, rain, lightning) asks this. It is a pure function of
 * the world seed, a position and the weather clock, so the server only syncs the
 * clock and the {@link WeatherMode}, never cloud data, and every client agrees. It is libstonebreak's ({@code sbg_clouds},
 * {@code native/src/game/weather/clouds.cpp}, #480) and may be asked from any thread.
 *
 * <p>The field lives in <em>cloud space</em>: world space minus the wind drift.
 * Each {@link #CELL}-block cloud-space cell carries eight noise channels that
 * depend on neither the weather nor the time. The renderer uploads those ({@link #rows}) and does on the GPU what the C++ does here
 * ({@code cloud_field.glsl}), so neither changing weather nor passing time ever
 * re-uploads the maps — they only change uniforms. The numbers below are what the shaders get; what each does is said in {@code stonebreak/weather.h}.</p>
 */
public final class CloudField {

    /** Horizontal size of a cloud cell, in blocks. */
    public static final int CELL = WeatherAbi.SBG_CLOUD_CELL;
    /** Vertical quantum of cloud bases and tops, in blocks. */
    public static final int VOXEL = WeatherAbi.SBG_CLOUD_VOXEL;

    /**
     * Wind shear: blocks downwind per block above {@link #SHEAR_PIVOT_Y}; the drawn cloud at height y is the field shifted
     * that far (cloud_field.glsl {@code cloudLeanAt}). The field's 2D columns are the cloud at the pivot.
     */
    public static final float SHEAR = WeatherAbi.SBG_CLOUD_SHEAR;
    public static final float SHEAR_PIVOT_Y = WeatherAbi.SBG_CLOUD_SHEAR_PIVOT_Y;

    public static final float COVERAGE_THRESHOLD = WeatherAbi.SBG_CLOUD_THRESHOLD;
    public static final float COVERAGE_BIAS_SPAN = WeatherAbi.SBG_CLOUD_BIAS_SPAN;
    public static final float COVERAGE_EDGE = WeatherAbi.SBG_CLOUD_EDGE;
    public static final float DOME_RAMP = WeatherAbi.SBG_CLOUD_DOME_RAMP;
    public static final float STABLE_BUILD_RAMP = WeatherAbi.SBG_CLOUD_STABLE_BUILD;
    public static final float UNSTABLE_BUILD_RAMP = WeatherAbi.SBG_CLOUD_UNSTABLE_BUILD;
    public static final float TOWER_RAMP = WeatherAbi.SBG_CLOUD_TOWER_RAMP;
    public static final float STABLE_HEIGHT = WeatherAbi.SBG_CLOUD_STABLE_HEIGHT;
    public static final float UNSTABLE_HEIGHT = WeatherAbi.SBG_CLOUD_UNSTABLE_HEIGHT;
    public static final float LIFT_MIN = WeatherAbi.SBG_CLOUD_LIFT_MIN;
    public static final float LIFT_MAX = WeatherAbi.SBG_CLOUD_LIFT_MAX;
    public static final float LIFT_INSTABILITY = WeatherAbi.SBG_CLOUD_LIFT_INSTABILITY;
    public static final float LIFT_WETNESS = WeatherAbi.SBG_CLOUD_LIFT_WETNESS;
    public static final float LIFT_FAIR_WETNESS = WeatherAbi.SBG_CLOUD_LIFT_FAIR_WETNESS;
    public static final float ORGANISATION_WEIGHT = WeatherAbi.SBG_CLOUD_ORGANISATION;
    public static final float ORGANISED_WEIGHT = WeatherAbi.SBG_CLOUD_ORGANISED;
    public static final float ORGANISED_LO = WeatherAbi.SBG_CLOUD_ORGANISED_FROM;
    public static final float ORGANISED_HI = WeatherAbi.SBG_CLOUD_ORGANISED_TO;
    public static final float FAIR_ORGANISATION = WeatherAbi.SBG_CLOUD_FAIR_ORGANISATION;
    public static final float ORGANISED_COVERAGE_LIFT = WeatherAbi.SBG_CLOUD_ORGANISED_COVERAGE;
    public static final float ORGANISED_WETNESS_LIFT = WeatherAbi.SBG_CLOUD_ORGANISED_WETNESS;
    public static final float WETNESS_CELL_WEIGHT = WeatherAbi.SBG_CLOUD_CELL_WETNESS;
    public static final float SIZE_SPREAD = WeatherAbi.SBG_CLOUD_SIZE_SPREAD;

    private static final float[] WIND = new float[2], SIZES = new float[9];

    static {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(36);
            WeatherAbi.sbg_wind(out);
            System.arraycopy(Scratch.floats(out, 2), 0, WIND, 0, 2);
            WeatherAbi.sbg_cloud_sizes(out);
            System.arraycopy(Scratch.floats(out, 9), 0, SIZES, 0, 9);
        }
    }

    /** {@code sbg_clouds*}; it goes with this object. */
    private final MemorySegment clouds;

    public CloudField(long worldSeed) {
        this(worldSeed, Inversion.FORCED);
    }

    /** With every inversion held at {@code inversion}, unless that is NaN. */
    CloudField(long worldSeed, float inversion) {
        MemorySegment made = WeatherAbi.sbg_clouds_create(worldSeed, inversion);
        if (made.equals(MemorySegment.NULL)) throw new IllegalStateException(GameLibrary.error());
        clouds = made.reinterpret(Arena.ofAuto(), WeatherAbi::sbg_clouds_destroy);
    }

    /** The {@code sbg_clouds*}. */
    MemorySegment handle() {
        return clouds;
    }

    // --- Space -----------------------------------------------------------------

    /** Unit wind direction, x component (render space XZ). */
    public static float windDirX() {
        return WIND[0];
    }

    /** Unit wind direction, z component. */
    public static float windDirZ() {
        return WIND[1];
    }

    public static double driftX(double weatherSeconds) {
        return WeatherAbi.sbg_cloud_drift_x(weatherSeconds);
    }

    public static double driftZ(double weatherSeconds) {
        return WeatherAbi.sbg_cloud_drift_z(weatherSeconds);
    }

    /** The cloud-space cell above world column ({@code worldX}, {@code worldZ}). */
    public static int cellX(double worldX, double weatherSeconds) {
        return WeatherAbi.sbg_cloud_cell_x(worldX, weatherSeconds);
    }

    public static int cellZ(double worldZ, double weatherSeconds) {
        return WeatherAbi.sbg_cloud_cell_z(worldZ, weatherSeconds);
    }

    // --- Noise -----------------------------------------------------------------

    /**
     * The raw noise of {@code width * height} cloud-space cells from ({@code cellX}, {@code cellZ}) on, x fastest, four bytes a cell in each map: the
     * exact bytes the GPU's two RGBA8 maps hold.
     */
    public void rows(int cellX, int cellZ, int width, int height, MemorySegment channels, MemorySegment life) {
        GameLibrary.check(WeatherAbi.sbg_clouds_rows(clouds, cellX, cellZ, width, height, channels, life));
    }

    /**
     * How far each size's pair of fields has turned at a moment: the weights
     * (cos, sin) of its two fields.
     */
    public record Life(float heapCos, float heapSin, float cloudCos, float cloudSin, float puffCos, float puffSin) {
        public static Life at(double weatherSeconds) {
            try (Scratch s = Scratch.open()) {
                MemorySegment out = s.bytes(24);
                WeatherAbi.sbg_cloud_life(weatherSeconds, out);
                float[] l = Scratch.floats(out, 6);
                return new Life(l[0], l[1], l[2], l[3], l[4], l[5]);
            }
        }
    }

    /** The shares of heaps, clouds and puffs on a stable, an ordinary and an unstable day (0, 1, 2), for the shaders. */
    public static float[] sizes(int day) {
        return new float[]{SIZES[3 * day], SIZES[3 * day + 1], SIZES[3 * day + 2]};
    }

    // --- The cloud over a place --------------------------------------------------

    /**
     * What falls at each of {@code places} (x, z of each) under {@code weather} and around the ground of {@code relief}, and the top of the cloud it
     * falls from: for a server, which has no {@link WeatherMap}.
     */
    public void rain(WeatherState weather, TerrainRelief relief, double[] places, float[] rain, int[] topY) {
        int count = places.length / 2;
        try (Scratch s = Scratch.open()) {
            MemorySegment all = s.bytes(8L * places.length), rains = s.bytes(4L * count), tops = s.bytes(4L * count);
            MemorySegment.copy(places, 0, all, ValueLayout.JAVA_DOUBLE, 0, places.length);
            GameLibrary.check(WeatherAbi.sbg_sky_rain(clouds, weather.handle(), relief.handle(), all, count, rains, tops));
            MemorySegment.copy(rains, ValueLayout.JAVA_FLOAT, 0, rain, 0, count);
            MemorySegment.copy(tops, ValueLayout.JAVA_INT, 0, topY, 0, count);
        }
    }

    // --- The steps from noise to a column, one by one. The game asks for whole places (ClientWeather); these are for the tests ------------------

    /**
     * The channels of a cloud field position at a moment, each 0..1.
     *
     * @param cumulus      individual clouds, of the sizes the day makes
     * @param wetness      large-scale moisture: which type the clouds are
     * @param detail       gentle variation of the tops
     * @param organisation mesoscale organisation: smooth over kilometres
     * @param cell         the stratocumulus cells ({@link CloudCells}), which only matter under an {@link Inversion}
     */
    record Channels(float cumulus, float wetness, float detail, float organisation, float cell) {
        private static Channels of(MemorySegment ch) {
            return new Channels(sbg_cloud_channels.get_cumulus(ch), sbg_cloud_channels.get_wetness(ch), sbg_cloud_channels.get_detail(ch),
                    sbg_cloud_channels.get_organisation(ch), sbg_cloud_channels.get_cell(ch));
        }

        /** A {@code sbg_cloud_channels}. */
        MemorySegment in(Scratch s) {
            return s.floats(cumulus, wetness, detail, organisation, cell);
        }
    }

    /** The channels in the middle of a cloud-space cell at a moment, unfiltered. */
    Channels channelsAt(int cellX, int cellZ, double weatherSeconds, float instability) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(sbg_cloud_channels.BYTES);
            GameLibrary.check(WeatherAbi.sbg_clouds_in_cell(clouds, cellX, cellZ, weatherSeconds, instability, out));
            return Channels.of(out);
        }
    }

    /** The channels at cloud-space position ({@code cloudX}, {@code cloudZ}) on a day of {@code instability}, smooth between the cells. */
    Channels sample(double cloudX, double cloudZ, double weatherSeconds, float instability) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(sbg_cloud_channels.BYTES);
            GameLibrary.check(WeatherAbi.sbg_clouds_sample(clouds, cloudX, cloudZ, weatherSeconds, instability, out));
            return Channels.of(out);
        }
    }

    /** Resolves channels under {@code bias}. */
    static CloudColumn resolve(Channels ch, WeatherBias bias) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(sbg_cloud_column.BYTES);
            GameLibrary.check(WeatherAbi.sbg_cloud_resolve(ch.in(s), bias.in(s), out));
            return CloudColumn.of(out);
        }
    }

    /** A column's own wetness under {@code bias}: it picks the column's {@link CloudType}, and so whether it rains. */
    static float wetness(Channels ch, WeatherBias bias) {
        try (Scratch s = Scratch.open()) {
            return WeatherAbi.sbg_cloud_wetness(ch.in(s), bias.in(s));
        }
    }

    /** How much cloud the system here has clumped up under {@code bias}, 0..1. */
    static float mass(Channels ch, WeatherBias bias) {
        try (Scratch s = Scratch.open()) {
            return WeatherAbi.sbg_cloud_mass(ch.in(s), bias.in(s));
        }
    }

    /** The column above world position ({@code worldX}, {@code worldZ}), smoothly filtered, terrain aside. */
    CloudColumn columnAt(double worldX, double worldZ, double weatherSeconds, WeatherBias bias) {
        return resolve(sample(worldX - driftX(weatherSeconds), worldZ - driftZ(weatherSeconds), weatherSeconds, bias.instability()), bias);
    }

    /** The bias {@code mode} applies to world column ({@code worldX}, {@code worldZ}) at {@code weatherSeconds}. */
    WeatherBias bias(WeatherMode mode, double worldX, double worldZ, double weatherSeconds) {
        return bias(mode, List.of(), worldX, worldZ, weatherSeconds);
    }

    /** The same with each zone that reaches the column blended over on top. */
    WeatherBias bias(WeatherMode mode, List<WeatherZone> zones, double worldX, double worldZ, double weatherSeconds) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(sbg_bias.BYTES);
            GameLibrary.check(WeatherAbi.sbg_clouds_bias(clouds, mode.ordinal(), WeatherZone.in(s, zones), zones.size(), worldX, worldZ, weatherSeconds, out));
            return WeatherBias.of(out);
        }
    }
}
