package com.stonebreak.ui.terrainMapper.visualization;

import com.stonebreak.ui.terrainMapper.visualization.impl.BiomeVisualizer;
import com.stonebreak.ui.terrainMapper.visualization.impl.FieldLook;
import com.stonebreak.ui.terrainMapper.visualization.impl.HeightVisualizer;
import com.stonebreak.ui.terrainMapper.visualization.impl.diffusion.RiverVisualizer;
import com.stonebreak.ui.terrainMapper.visualization.impl.diffusion.TopographyVisualizer;
import com.stonebreak.ui.terrainMapper.visualization.impl.diffusion.WaterVisualizer;
import com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Standard Generation's modes at the selected terrain scale, all read from the native generator a new world gets
 * ({@link NativeStandardColumns}: {@link com.stonebreak.world.generation.StandardShapeVersion#CURRENT}, the current
 * features): the heights, water, biomes and rivers that world builds, and the shape's own fields - continentalness
 * (the continent field the coast rule reads), erosion (1 - ruggedness), peaks and valleys (the mountain-range body) -
 * with the climate the biome selector reads. One native call fills every channel of a column, cached per spacing; up
 * close the columns carry the river / lake lattice, far out ({@link NativeStandardColumns#OVERVIEW_MIN_SPACING}) the
 * pointwise shape with the world's sea / lakes (no rivers). The Java noise stack (shapes 1-2, deprecated) is no longer read. Without the worldgen library (or
 * one older than {@code sbw_preview_column}) Standard shows no modes.
 */
final class StandardPreview implements GeneratorPreview {

    private static final List<VisualizerKind> MODES = List.of(
            VisualizerKind.HEIGHT, VisualizerKind.TOPOGRAPHY, VisualizerKind.CONTINENTALNESS, VisualizerKind.EROSION,
            VisualizerKind.PEAKS_VALLEYS, VisualizerKind.TEMPERATURE, VisualizerKind.MOISTURE,
            VisualizerKind.BIOME, VisualizerKind.WATER, VisualizerKind.RIVERS);

    private volatile TerrainScalePreset scale = TerrainScalePreset.ONE_TO_FOUR;

    /** The preset the next {@link #build} previews. */
    void setScale(TerrainScalePreset scale) {
        this.scale = scale == null ? TerrainScalePreset.ONE_TO_FOUR : scale;
    }

    TerrainScalePreset scale() {
        return scale;
    }

    /** Every mode reads the native columns: none without a worldgen library that has {@code sbw_preview_column}. */
    @Override
    public List<VisualizerKind> modes() {
        return com.stonebreak.world.generation.NativeTerrain.isAvailable()
                && com.stonebreak.world.generation.NativeCubeGenerator.hasPreviewColumn() ? MODES : List.of();
    }

    @Override
    public Built build(long seed, PreviewSampleStore store) {
        NativeStandardColumns columns = NativeStandardColumns.open(seed, scale);
        Map<VisualizerKind, NoiseVisualizer> visualizers = new EnumMap<>(VisualizerKind.class);
        if (columns == null) {
            return new Built(visualizers, null, null);
        }
        put(visualizers, VisualizerKind.HEIGHT, new HeightVisualizer(columns::height), PreviewChannel.HEIGHT, columns);
        put(visualizers, VisualizerKind.TOPOGRAPHY, new TopographyVisualizer(null), PreviewChannel.HEIGHT, columns);
        put(visualizers, VisualizerKind.CONTINENTALNESS, FieldLook.continentalness(), PreviewChannel.CONTINENT, columns);
        put(visualizers, VisualizerKind.EROSION, FieldLook.erosion(), PreviewChannel.RUGGEDNESS, columns);
        put(visualizers, VisualizerKind.PEAKS_VALLEYS, FieldLook.peaksValleys(), PreviewChannel.RANGES, columns);
        put(visualizers, VisualizerKind.TEMPERATURE, FieldLook.temperature(), PreviewChannel.TEMPERATURE, columns);
        put(visualizers, VisualizerKind.MOISTURE, FieldLook.moisture(), PreviewChannel.MOISTURE, columns);
        put(visualizers, VisualizerKind.BIOME, new BiomeVisualizer(null), PreviewChannel.BIOME, columns);
        put(visualizers, VisualizerKind.WATER, new WaterVisualizer(null), PreviewChannel.WATER, columns);
        put(visualizers, VisualizerKind.RIVERS, new RiverVisualizer(null), PreviewChannel.RIVER, columns);
        PreviewSource source = new PreviewSource(seed, columns.columns(), store, columns.overviewColumns(),
                NativeStandardColumns.OVERVIEW_MIN_SPACING);
        return new Built(visualizers, source, columns);
    }

    private static void put(Map<VisualizerKind, NoiseVisualizer> into, VisualizerKind kind, NoiseVisualizer look,
                            PreviewChannel channel, NativeStandardColumns columns) {
        into.put(kind, new NativeChannelVisualizer(look, channel, columns));
    }
}
