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
     * @param supercell one is about: it fills the sky with thick cloud, which costs far more than any other weather, so
     *                  no preset draws the clouds finer than half the screen's resolution then
     */
    VolumeSettings applyTo(VolumeSettings defaults, boolean supercell) {
        VolumeSettings s = defaults;
        // Blocks over which a cloud's shadow on other cloud fades: a tower shades its own foot.
        s.lightReach = 240f;
        s.skyReach = 24f;
        // How much of the light one step inside a cloud may take: a cloud's face is only a few steps deep.
        s.maxStepDepth = 0.55f;
        // A cloud's surface is mist (MIST in cloud_shape.glsl): it needs no finer steps than these.
        s.minStep = 3f;
        s.stepGrowth = 0.013f;
        // One cloud pixel of each 2x2 is marched a frame, the rest carried over from the last ones.
        s.interleave = 2;
        s.lightLayers[0] = s.lightLayers[1] = this == LOW ? 32 : 48;
        // Near the sample the cloud module looks toward the sun itself (sunCone).
        s.localLightStep = 0f;
        switch (this) {
            case LOW -> {
                s.minStep = 3.5f;
                s.maxStep = 56f;
                s.stepGrowth = 0.016f;
                s.maxStepDepth = 0.6f;
                s.localSkyStep = 0f;
            }
            case HIGH -> {
                if (!supercell) s.divisor = 1; // clouds as sharp as the screen, not half
                s.localQuality = 1;
                s.bakeBudget *= 2;
            }
            default -> { }
        }
        return s;
    }
}
