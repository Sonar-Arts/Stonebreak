package com.stonebreak.rendering.gameWorld.clouds;

import com.openmason.engine.rendering.volume.VolumeSettings;

/**
 * Player-facing cloud preset: what the clouds are drawn with, never where they are, so everyone sees the same sky.
 * {@link #OFF} draws none and casts no shadow; it still rains.
 */
public enum CloudQuality {
    OFF("Off", 64, 32),
    LOW("Low", 64, 32),
    MEDIUM("Medium", 64, 32),
    HIGH("High", 128, 64);

    public static final CloudQuality DEFAULT = MEDIUM;

    private final String label;
    /** Texels a side of the noise the clouds are carved from, and of the one that frays their edges. */
    final int shapeTexels, detailTexels;

    CloudQuality(String label, int shapeTexels, int detailTexels) {
        this.label = label;
        this.shapeTexels = shapeTexels;
        this.detailTexels = detailTexels;
    }

    public String label() {
        return label;
    }

    /** Parses a persisted name; unknown or null values give {@link #DEFAULT}. */
    public static CloudQuality parse(String name) {
        for (CloudQuality q : values()) {
            if (q.name().equalsIgnoreCase(name)) return q;
        }
        return DEFAULT;
    }

    /** Whether samples look toward the sun through the carved cloud, or read the coarse light volume alone. */
    boolean sunCone() {
        return this != LOW;
    }

    /**
     * Sets what this preset changes of the engine's {@code defaults}.
     *
     * @param storm one is about: its thick cloud costs several times what any other weather does, so every preset then
     *              draws the clouds at a third of the screen's resolution, and in longer steps
     */
    VolumeSettings applyTo(VolumeSettings defaults, boolean storm) {
        VolumeSettings s = defaults;
        // Blocks over which a cloud's shadow on other cloud fades: a tower shades its own foot.
        s.lightReach = 240f;
        s.skyReach = 24f;
        // How much of the light one step inside a cloud may take: a cloud's face is only a few steps deep.
        s.maxStepDepth = 0.55f;
        // Inside a cloud; the march halves them at its surface, which is mist (MIST in cloud_shape.glsl) and needs no finer.
        s.minStep = 4.5f;
        s.stepGrowth = 0.02f;
        // Grown that long already, the farthest steps are not stretched again: they missed the thin edges, which showed as grain.
        s.lowStride = 1f;
        // One cloud pixel of each 2x2 is marched a frame, the rest carried over from the last ones.
        s.interleave = 2;
        s.lightLayers[0] = s.lightLayers[1] = this == LOW ? 32 : 48;
        // Near the sample the cloud module looks toward the sun itself (sunCone).
        s.localLightStep = 0f;
        switch (this) {
            case LOW -> {
                s.minStep = 5.2f;
                s.maxStep = 56f;
                s.stepGrowth = 0.024f;
                s.maxStepDepth = 0.6f;
                s.localSkyStep = 0f;
            }
            case HIGH -> {
                s.divisor = 1; // clouds as sharp as the screen, not half
                s.localQuality = 1;
                s.bakeBudget *= 2;
            }
            default -> { }
        }
        if (storm) {
            s.divisor = 3;
            s.minStep = 8f;
            s.stepGrowth = 0.03f;
            // Longer steps are grainier: more frames averaged. Much more, and edges flown past turn blocky.
            s.historyWeight = 0.95f;
        }
        return s;
    }
}
