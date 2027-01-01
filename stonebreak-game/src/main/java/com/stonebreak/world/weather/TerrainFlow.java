package com.stonebreak.world.weather;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.WeatherAbi;
import com.stonebreak.abi.WeatherAbi.sbg_cloud_column;

import java.lang.foreign.MemorySegment;

/**
 * How terrain pushes cloud around: wind piles it up on the windward face of high ground, light cloud is steered around ground that rises through the
 * cloud layer while massive cloud rides over, and cloud reaches the surface but is never inside it. The rules are libstonebreak's
 * ({@code native/src/game/weather/relief.cpp}); these are the numbers for {@code cloudTerrainFlow},
 * {@code cloudPileup} and {@code cloudTerrainClip} in {@code shaders/clouds/cloud_field.glsl}.
 */
public final class TerrainFlow {

    /** Coverage bias where cloud squeezes past a mountain. */
    public static final float CONVERGE = WeatherAbi.SBG_FLOW_CONVERGE;
    /** Coverage bias on a windward face at full pile-up. */
    public static final float PILEUP_COVERAGE = WeatherAbi.SBG_FLOW_PILEUP;
    /** A cloud's mass below the low mark goes around a mountain; past the high mark it goes over. */
    public static final float PASS_MASS_LO = WeatherAbi.SBG_FLOW_PASS_FROM;
    public static final float PASS_MASS_HI = WeatherAbi.SBG_FLOW_PASS_TO;
    /** Cloud fades out over this many blocks below the relief's surface. */
    public static final float CLIP_SINK = WeatherAbi.SBG_FLOW_CLIP_SINK;

    private TerrainFlow() {}

    // --- One step at a time, for the tests ------------------------------------

    /**
     * Steering around the ground.
     *
     * @param shiftX   blocks to add to the cloud-map lookup position
     * @param shiftZ   blocks to add to the cloud-map lookup position
     * @param coverage added to the coverage bias (squeezed cloud thickens)
     */
    record Flow(float shiftX, float shiftZ, float coverage) {
        static final Flow NONE = new Flow(0f, 0f, 0f);
    }

    /** How a cloud of {@code mass} (0..1) is steered around the ground here. */
    static Flow around(TerrainRelief.Sample r, float mass) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(12);
            GameLibrary.check(WeatherAbi.sbg_flow_around(r.in(s), mass, out));
            float[] f = Scratch.floats(out, 3);
            return new Flow(f[0], f[1], f[2]);
        }
    }

    /** What is left of {@code col} over ground at {@code height}. */
    static CloudColumn aboveGround(CloudColumn col, float height) {
        try (Scratch s = Scratch.open()) {
            MemorySegment in = s.bytes(sbg_cloud_column.BYTES), out = s.bytes(sbg_cloud_column.BYTES);
            sbg_cloud_column.set_density(in, col.density());
            sbg_cloud_column.set_type(in, col.type() == null ? -1 : col.type().ordinal());
            sbg_cloud_column.set_base_y(in, col.baseY());
            sbg_cloud_column.set_top_y(in, col.topY());
            sbg_cloud_column.set_build(in, col.build());
            sbg_cloud_column.set_wet(in, col.wet());
            GameLibrary.check(WeatherAbi.sbg_flow_above_ground(in, height, out));
            return CloudColumn.of(out);
        }
    }

    /** How much cloud survives at altitude {@code y} over ground at {@code height}: 0 in it, 1 above it. */
    static float clip(float height, float y) {
        return WeatherAbi.sbg_flow_clip(height, y);
    }
}
