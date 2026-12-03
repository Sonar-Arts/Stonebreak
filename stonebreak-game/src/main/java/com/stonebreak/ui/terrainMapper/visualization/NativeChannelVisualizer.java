package com.stonebreak.ui.terrainMapper.visualization;

/**
 * A Standard preview mode: one {@link PreviewChannel} of the native columns ({@link NativeStandardColumns}), drawn by
 * another mode's colours. Everything but {@link #sample} and {@link #channel} is the wrapped visualizer's (its
 * palette, contour post-pass, readout), so Standard's Topography, Water, Rivers and Biome look exactly like the
 * DaedalusTGM-Exp map's. The wrapped visualizer's own {@code sample} is never called.
 */
final class NativeChannelVisualizer implements NoiseVisualizer {

    private final NoiseVisualizer look;
    private final PreviewChannel channel;
    private final NativeStandardColumns columns;

    NativeChannelVisualizer(NoiseVisualizer look, PreviewChannel channel, NativeStandardColumns columns) {
        this.look = look;
        this.channel = channel;
        this.columns = columns;
    }

    @Override public String displayName() { return look.displayName(); }

    /** The world's own column (rivers and lakes): what {@link PreviewSource} serves below its overview spacing. */
    @Override
    public float sample(int worldX, int worldZ) {
        return columns.channel(channel, worldX, worldZ, true);
    }

    @Override public PreviewChannel channel() { return channel; }
    @Override public float normalize(float raw) { return look.normalize(raw); }
    @Override public int colorFor(float normalized) { return look.colorFor(normalized); }
    @Override public String formatValue(float raw) { return look.formatValue(raw); }

    @Override
    public void postProcess(float[] raw, int[] pixels, int width, int height, float blocksPerSample) {
        look.postProcess(raw, pixels, width, height, blocksPerSample);
    }
}
