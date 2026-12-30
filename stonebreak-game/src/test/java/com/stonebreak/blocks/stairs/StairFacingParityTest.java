package com.stonebreak.blocks.stairs;

import com.openmason.engine.voxel.stamp.BlockStamps;
import com.stonebreak.rendering.sbo.StampFixtures;
import com.stonebreak.rendering.sbo.SboStamps;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonebreak.blocks.BlockMeta;
import com.stonebreak.blocks.BlockRenderState;
import com.stonebreak.blocks.BlockType;
import com.openmason.engine.model.Facing;
import com.stonebreak.blocks.SboFacing;
import com.stonebreak.format.sbo.SBOParseResult;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Parity of the stair migration onto the generic SBO facing (2026-12-04), against the old system FROZEN before
 * the port ({@code stairs/stair-parity-frozen.json}: per stair type and climbing direction, the old
 * {@code stairs:facing=<climb>} state's collision boxes and every triangle its stamp drew). The re-authored models
 * (low front step at +Z) placed with generic facing {@link StairState#genericFacing}{@code (climb)} must collide
 * and draw exactly the same staircase.
 */
class StairFacingParityTest {

    private static final BlockType[] STAIRS = {BlockType.OAK_STAIRS, BlockType.ELM_STAIRS, BlockType.PINE_STAIRS,
            BlockType.DRY_OAK_STAIRS};

    private static String r(float v) {
        return String.format(java.util.Locale.ROOT, "%.4f", Math.abs(v) < 5e-5f ? 0f : v);
    }

    /** Every drawn triangle, each rotated to its smallest starting corner (winding kept), sorted. */
    private static List<String> triangles(float[] p) {
        List<String> out = new ArrayList<>();
        for (int t = 0; t < p.length; t += 27) { // three vertices of nine floats
            String[] v = new String[3];
            for (int k = 0; k < 3; k++) {
                int b = t + k * 9;
                v[k] = r(p[b]) + "," + r(p[b + 1]) + "," + r(p[b + 2]);
            }
            int min = 0;
            for (int k = 1; k < 3; k++) if (v[k].compareTo(v[min]) < 0) min = k;
            out.add(v[min] + " " + v[(min + 1) % 3] + " " + v[(min + 2) % 3]);
        }
        out.sort(null);
        return out;
    }

    private static List<String> boxes(List<float[]> boxes) {
        List<String> out = new ArrayList<>();
        for (float[] b : boxes) {
            StringBuilder sb = new StringBuilder();
            for (float f : b) sb.append(r(f)).append(' ');
            out.add(sb.toString().trim());
        }
        out.sort(null);
        return out;
    }

    private static List<String> strings(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.asText()));
        return out;
    }

    @Test
    void everyStairCollidesAndDrawsAsBeforeTheMigration() throws Exception {
        JsonNode frozen;
        try (InputStream in = getClass().getResourceAsStream("/stairs/stair-parity-frozen.json")) {
            assertNotNull(in, "frozen capture missing");
            frozen = new ObjectMapper().readTree(in);
        }
        Map<BlockType, SBOParseResult> stamped = StampFixtures.shipped();
        stamped.keySet().retainAll(List.of(STAIRS));
        BlockStamps stamps = SboStamps.of(stamped, StampFixtures.ONE_LAYER);

        int cases = 0;
        for (BlockType t : STAIRS) {
            assertTrue(SboFacing.enabled(t), t + " uses the generic facing");
            for (Facing climb : Facing.values()) {
                JsonNode was = frozen.get(t.name() + "/" + climb.name());
                assertNotNull(was, "frozen case " + t + "/" + climb);
                Facing facing = StairState.genericFacing(climb);
                assertEquals(climb, StairState.ascending(facing));
                assertEquals(strings(was.get("boxes")), boxes(StairShape.of(t).cellBoxes(facing)),
                        t + " climbing " + climb + ": collision");
                String key = BlockRenderState.meshVariantKey(BlockMeta.withFacing(null, facing));
                int stamp = stamps.find(t.getId(), key);
                assertTrue(stamp != BlockStamps.NONE, t + " at " + facing);
                assertEquals(strings(was.get("triangles")), triangles(stamps.geometry(stamp).vertices()), t + " climbing " + climb + ": mesh");
                cases++;
            }
        }
        assertEquals(16, cases);
    }
}
