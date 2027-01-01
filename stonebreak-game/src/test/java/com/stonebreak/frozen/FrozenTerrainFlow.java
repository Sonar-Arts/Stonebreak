package com.stonebreak.frozen;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 */
public final class FrozenTerrainFlow {

    /** Half-width of the band in which ground goes from below a cloud's level to blocking it, blocks. */
    public static final float BLOCK_MARGIN = 16f;
    /** How far blocked cloud is steered around a mountain, blocks. */
    public static final float DEFLECT_REACH = 96f;
    /** Coverage bias where cloud squeezes past a mountain. */
    public static final float CONVERGE = 0.3f;
    /** Coverage bias on a windward face at full pile-up. */
    public static final float PILEUP_COVERAGE = 0.6f;
    /**
     * A cloud's mass is how far it has grown toward its type's full height (the
     * dome, 0..1; see {@link FrozenCloudField#mass}). Below the low mark it goes
     * around a mountain; past the high mark it goes over.
     */
    public static final float PASS_MASS_LO = 0.4f;
    public static final float PASS_MASS_HI = 0.9f;
    /**
     * Cloud fades out over this many blocks below the relief's surface. The
     * relief is coarse, so this lets cloud reach the real ground everywhere;
     * the terrain itself hides whatever lies below it.
     */
    public static final float CLIP_SINK = 4f;
    /**
     * Altitude steering is judged at, for the clouds, rain and lightning alike:
     * low in the slab, where the rain clouds' bases are and terrain matters most.
     */
    public static final float REFERENCE_Y = 168f;

    /**
     * Steering around the ground at one altitude.
     *
     * @param shiftX   blocks to add to the cloud-map lookup position
     * @param shiftZ   blocks to add to the cloud-map lookup position
     * @param coverage added to the coverage bias (squeezed cloud thickens)
     */
    public record Flow(float shiftX, float shiftZ, float coverage) {
        public static final Flow NONE = new Flow(0f, 0f, 0f);
    }

    private FrozenTerrainFlow() {}

    /** Coverage bias from cloud piling up against the windward face here. */
    public static float pileup(FrozenTerrainRelief.Sample r) {
        return PILEUP_COVERAGE * r.pileup();
    }

    /**
     * How the ground steers light cloud at {@link #REFERENCE_Y}, from smoothed
     * height {@code smooth} and its slope: the raw field {@link FrozenTerrainRelief}
     * smooths and bakes per cell.
     */
    public static Flow steer(float smooth, float gradX, float gradZ) {
        float y = REFERENCE_Y;
        float block = FrozenCloudField.smoothstep(y - BLOCK_MARGIN, y + BLOCK_MARGIN, smooth);
        float g = (float) Math.hypot(gradX, gradZ);
        // Height the ground reaches a deflection's length uphill.
        float reach = smooth + g * DEFLECT_REACH;
        float steer = FrozenCloudField.smoothstep(y - BLOCK_MARGIN, y + BLOCK_MARGIN, reach) * (1f - block);
        if (steer <= 0f || g <= 1e-4f) return Flow.NONE;
        return new Flow(gradX / g * DEFLECT_REACH * steer, gradZ / g * DEFLECT_REACH * steer, CONVERGE * steer);
    }

    /**
     * How a cloud of {@code mass} (0..1, {@link FrozenCloudField#mass}) is steered
     * around the ground here: the baked steering, less as the cloud gets massive.
     * Mirrored by {@code cloudTerrainFlow} in cloud_field.glsl.
     */
    public static Flow around(FrozenTerrainRelief.Sample r, float mass) {
        float hold = 1f - FrozenCloudField.smoothstep(PASS_MASS_LO, PASS_MASS_HI, mass);
        if (hold <= 0f || r.steer() <= 0f) return Flow.NONE;
        return new Flow(r.shiftX() * hold, r.shiftZ() * hold, CONVERGE * r.steer() * hold);
    }

    /**
     * The cloud over a world position at {@code weatherSeconds} as rain and
     * lightning see it: smoothly filtered, under the weather {@code local} there,
     * piled up and steered around the ground {@code r}, and none inside it. The
     * same rule the clouds are drawn with ({@code cloudColumnAt} in cloud_field.glsl).
     */
    public static FrozenCloudColumn columnAt(FrozenCloudField field, FrozenWeatherBias local, FrozenTerrainRelief.Sample r,
                                       double worldX, double worldZ, double weatherSeconds) {
        FrozenWeatherBias bias = local.plus(pileup(r), 0f);
        double cx = FrozenCloudField.cloudX(worldX, weatherSeconds), cz = FrozenCloudField.cloudZ(worldZ, weatherSeconds);
        FrozenCloudField.Channels ch = field.sample(cx, cz, weatherSeconds, bias.instability());
        Flow flow = around(r, FrozenCloudField.mass(ch, bias));
        if (flow != Flow.NONE) {
            ch = field.sample(cx + flow.shiftX(), cz + flow.shiftZ(), weatherSeconds, bias.instability());
            bias = bias.plus(flow.coverage(), 0f);
        }
        return aboveGround(FrozenCloudField.resolve(ch, bias), r.height());
    }

    /**
     * What is left of {@code col} over ground at {@code height}: the ground cuts off its
     * bottom, and ground taller than the cloud leaves none, so a peak stands clear of a
     * deck it reaches above.
     */
    public static FrozenCloudColumn aboveGround(FrozenCloudColumn col, float height) {
        if (col.isClear() || height <= col.baseY()) return col;
        int base = (int) Math.ceil(height / FrozenCloudField.VOXEL) * FrozenCloudField.VOXEL;
        return base >= col.topY() ? FrozenCloudColumn.CLEAR
                : new FrozenCloudColumn(col.density(), col.type(), base, col.topY(), col.build(), col.wet());
    }

    /** How much cloud survives at altitude {@code y} over this ground: 0 in it, 1 above it. */
    public static float clip(FrozenTerrainRelief.Sample r, float y) {
        return FrozenCloudField.smoothstep(r.height() - CLIP_SINK, r.height(), y);
    }
}
