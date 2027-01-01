package com.stonebreak.frozen;

/** The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit. */
public enum FrozenStandardShapeVersion {

    /**
     * The 2026-11-01 distillation of DaedalusTGM-Exp v4 (DistilledShape {@code FITTED}): the original height curve, no
     * surface features. Worlds saved without {@code standardShape} in world.json.
     */
    V1(1, FrozenHeightCurveVersion.V1, false),
    /**
     * 2026-11-19: distilled from DaedalusTGM-Exp-2 ({@code exp2-r3}; no WorldClim lineage): refitted shape with lowland
     * landform provinces, dendritic tributaries and an open ocean with shelf and abyss ({@code FITTED_V2}), the
     * height-curve v2 sea bands, inland pits as lakes, and the DaedalusTGM worlds' surface features driven by distilled
     * channels: sea-floor materials, land-surface materials, boulders and vegetation density.
     */
    V2(2, FrozenHeightCurveVersion.V2, true),
    /**
     * 2026-12-01: shape 2 plus DaedalusTGM-Exp-2's ocean layer (native {@code shape.cpp P3} only - no Java mirror, the
     * Java height path is deprecated: {@code DistilledShape} refuses this version; ported from controls2.py): ocean
     * basins that drown the continent field far from spawn (EXP-2's continentalness), a sharper-able coast rule, an
     * abyssal floor stage, ocean tectonics (trenches, mid-ocean ridges with an axial rift, abyssal hills, slope
     * canyons), hotspot seamounts / volcanic islands and coast-complexity provinces (archipelagos, skerries). Same
     * height curve, channels and surface features as shape 2.
     */
    V3(3, FrozenHeightCurveVersion.V2, true);

    /** The shape of Standard worlds saved without one (older saves). */
    public static final FrozenStandardShapeVersion LEGACY = V1;
    /** The shape new Standard worlds get. */
    public static final FrozenStandardShapeVersion CURRENT = V3;

    private final int number;
    private final FrozenHeightCurveVersion curve;
    private final boolean surfaceFeatures;

    FrozenStandardShapeVersion(int number, FrozenHeightCurveVersion curve, boolean surfaceFeatures) {
        this.number = number;
        this.curve = curve;
        this.surfaceFeatures = surfaceFeatures;
    }

    /** The persisted / native / handshake number. */
    public int number() {
        return number;
    }

    /** The height curve this shape's blocks are laid out with (v2: the shallows / shelf / deep sea bands). */
    public FrozenHeightCurveVersion heightCurve() {
        return curve;
    }

    /**
     * Whether the world gets the channel-driven surface features (sea floor, land surface, boulders, vegetation): the
     * native generator distils the channels from the shape itself (shape.cpp {@code standardChannels}).
     */
    public boolean surfaceFeatures() {
        return surfaceFeatures;
    }

    /** The rock shape bank the world's boulders read (0 = none). Fixed per version like the bank of a feature set. */
    public int rockBank() {
        return surfaceFeatures ? 1 : 0;
    }

    /** {@code version}, or {@link #CURRENT} when null. */
    public static FrozenStandardShapeVersion orCurrent(FrozenStandardShapeVersion version) {
        return version == null ? CURRENT : version;
    }

    /** The version numbered {@code number}; null for an unknown number. */
    public static FrozenStandardShapeVersion of(int number) {
        for (FrozenStandardShapeVersion v : values()) {
            if (v.number == number) {
                return v;
            }
        }
        return null;
    }

    /** A persisted number; {@code fallback} when missing (negative) or unknown. */
    public static FrozenStandardShapeVersion of(long number, FrozenStandardShapeVersion fallback) {
        if (number < 0 || number > Integer.MAX_VALUE) {
            return fallback;
        }
        FrozenStandardShapeVersion v = of((int) number);
        return v != null ? v : fallback;
    }
}
