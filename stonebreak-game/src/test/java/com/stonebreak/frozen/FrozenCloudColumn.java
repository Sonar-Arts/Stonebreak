package com.stonebreak.frozen;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 */
public record FrozenCloudColumn(float density, FrozenCloudType type, int baseY, int topY, float build, float wet) {

    public static final FrozenCloudColumn CLEAR = new FrozenCloudColumn(0f, null, 0, 0, 0f, 0f);

    /**
     * Share of a fully grown column's rain that the smallest cloud drops: a
     * little shower falls lighter than the cloud mass a front brings.
     */
    public static final float SMALL_CLOUD_RAIN = 0.3f;

    public boolean isClear() {
        return density <= 0f;
    }

    /**
     * Rain or snow falling from this column, in [0, 1]: each type's
     * {@link FrozenCloudType#rain rate} by its share of the column (so rain fades in
     * across a type boundary instead of switching on), times the density, and
     * lighter for smaller clouds. Mirrored by {@code cloudPrecipitation} in
     * cloud_field.glsl.
     */
    public float precipitation() {
        if (isClear()) return 0f;
        float[] w = FrozenCloudType.weights(wet);
        float rate = 0f;
        for (FrozenCloudType t : FrozenCloudType.values()) rate += w[t.ordinal()] * t.rain;
        return density * rate * (SMALL_CLOUD_RAIN + (1f - SMALL_CLOUD_RAIN) * build);
    }
}
