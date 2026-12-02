package com.stonebreak.ui.terrainMapper.visualization;

/**
 * The per-column terrain values the preview draws from. Several visualizers render the same
 * channel (Height and Topography are both {@link #HEIGHT}), which is why the preview caches
 * channels rather than pictures: one sampled column serves every mode that reads it.
 */
public enum PreviewChannel {
    /** Final surface height, in blocks. */
    HEIGHT,
    /** Water level, in blocks, or {@code TerrainTile.NO_WATER} where the column is dry. */
    WATER,
    /** {@code BiomeType} ordinal. */
    BIOME,
    /** River feature code: flow octant, still water, undercut, overhang or dry ({@link
     *  com.stonebreak.ui.terrainMapper.visualization.impl.diffusion.RiverVisualizer#code}). */
    RIVER,
    /** Standard shape field: continentalness, 0 at the coast rule's midpoint, above 0 inland (native preview). */
    CONTINENT,
    /** Standard shape field: mountain-range body in [0, 1]. */
    RANGES,
    /** Standard shape field: valley / texture ruggedness in [0, 1] (0 at sea). */
    RUGGEDNESS,
    /** Temperature in [0, 1] as the biome selector sees it (Standard). */
    TEMPERATURE,
    /** Moisture in [0, 1] as the biome selector sees it (Standard). */
    MOISTURE;

    public static final int COUNT = values().length;
}
