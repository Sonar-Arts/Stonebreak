package com.stonebreak.world.generation;

import com.stonebreak.abi.GenerationAbi;

/**
 * Which version of the Standard (noise) generator's distilled shape a {@link TerrainGeneratorType#STANDARD} world was
 * created with: fixed at creation and saved with the world (world.json {@code "standardShape"}), part of its identity
 * like the seed and the terrain scale. A saved world keeps its shape forever, so cubes generated after an update never
 * meet older cubes at a seam; new worlds get {@link #CURRENT}. What belongs to a shape besides its heights - the height
 * curve, sea floor, land surface, boulders, plants - is in libstonebreak ({@code sbg_standard_shapes}).
 *
 * <p>Separate from {@link HeightCurveVersion} and {@link WorldFeatureVersion} on purpose: Standard worlds created before
 * this field existed already carry those (they ignored them), so their values cannot select Standard terrain. DaedalusTGM
 * (DIFFUSION) worlds carry this value and ignore it.
 */
public enum StandardShapeVersion {

    /**
     * The 2026-11-01 distillation of DaedalusTGM-Exp v4: the original height curve, no
     * surface features. Worlds saved without {@code standardShape} in world.json.
     */
    V1,
    /**
     * 2026-11-19: distilled from DaedalusTGM-Exp-2 ({@code exp2-r3}; no WorldClim lineage): refitted shape with lowland
     * landform provinces, dendritic tributaries and an open ocean with shelf and abyss, the
     * height-curve v2 sea bands, inland pits as lakes, and the DaedalusTGM worlds' surface features driven by distilled
     * channels: sea-floor materials, land-surface materials, boulders and vegetation density.
     */
    V2,
    /**
     * 2026-12-01: shape 2 plus DaedalusTGM-Exp-2's ocean layer: ocean
     * basins that drown the continent field far from spawn (EXP-2's continentalness), a sharper-able coast rule, an
     * abyssal floor stage, ocean tectonics (trenches, mid-ocean ridges with an axial rift, abyssal hills, slope
     * canyons), hotspot seamounts / volcanic islands and coast-complexity provinces (archipelagos, skerries). Same
     * height curve, channels and surface features as shape 2.
     */
    V3;

    /** The shape of Standard worlds saved without one (older saves). */
    public static final StandardShapeVersion LEGACY = of(GenerationAbi.SBG_OLDEST_SHAPE);
    /** The shape new Standard worlds get. */
    public static final StandardShapeVersion CURRENT = of(GenerationAbi.SBG_CURRENT_SHAPE);

    /** The persisted / native / handshake number. */
    public int number() {
        return ordinal() + 1;
    }

    /** {@code version}, or {@link #CURRENT} when null. */
    public static StandardShapeVersion orCurrent(StandardShapeVersion version) {
        return version == null ? CURRENT : version;
    }

    /** The version numbered {@code number}; null for an unknown number. */
    public static StandardShapeVersion of(int number) {
        StandardShapeVersion[] all = values();
        return number >= 1 && number <= all.length ? all[number - 1] : null;
    }

    /** A persisted number; {@code fallback} when missing (negative) or unknown. */
    public static StandardShapeVersion of(long number, StandardShapeVersion fallback) {
        StandardShapeVersion v = number == (int) number ? of((int) number) : null;
        return v != null ? v : fallback;
    }
}
