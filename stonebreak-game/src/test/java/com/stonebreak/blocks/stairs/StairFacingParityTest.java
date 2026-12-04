package com.stonebreak.blocks.stairs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openmason.engine.voxel.IBlockType;
import com.openmason.engine.voxel.ILayerIndexProvider;
import com.openmason.engine.voxel.ITextureCoordProvider;
import com.openmason.engine.voxel.stamp.StampMeshProcessor.BlockStamp;
import com.openmason.engine.voxel.stamp.StampMeshProcessor.FaceStamp;
import com.openmason.engine.voxel.stamp.render.StampCache;
import com.openmason.engine.voxel.stamp.render.StampRendererAPI;
import com.stonebreak.blocks.BlockMeta;
import com.stonebreak.blocks.BlockRenderState;
import com.stonebreak.blocks.BlockType;
import com.openmason.engine.model.Facing;
import com.stonebreak.blocks.SboFacing;
import com.stonebreak.blocks.registry.BlockRegistry;
import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.rendering.sbo.SBOBlockBridge;
import com.stonebreak.rendering.sbo.SBOBlockRegistry;
import com.stonebreak.rendering.sbo.SboBlockModels;
import com.stonebreak.rendering.sbo.StampVariants;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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

    private static final class Textures implements ITextureCoordProvider, ILayerIndexProvider {
        @Override
        public float[] getBlockFaceUVs(IBlockType blockType, int face) {
            return new float[]{0f, 0f, 1f, 1f};
        }

        @Override
        public int getBlockFaceLayer(IBlockType blockType, int face) {
            return 0;
        }
    }

    private static String r(float v) {
        return String.format(java.util.Locale.ROOT, "%.4f", Math.abs(v) < 5e-5f ? 0f : v);
    }

    /** Every drawn triangle, each rotated to its smallest starting corner (winding kept), sorted. */
    private static List<String> triangles(BlockStamp s) {
        List<FaceStamp> all = new ArrayList<>(List.of(s.faces()));
        if (s.interior() != null) all.addAll(List.of(s.interior()));
        if (s.protruding() != null) for (FaceStamp[] row : s.protruding()) if (row != null) all.addAll(List.of(row));
        List<String> out = new ArrayList<>();
        for (FaceStamp f : all) {
            if (f == null || f.vertexCount() == 0) continue;
            float[] p = f.positions();
            for (int t = 0; t + 2 < f.vertexCount(); t += 3) {
                String[] v = new String[3];
                for (int k = 0; k < 3; k++) {
                    int b = (t + k) * 3;
                    v[k] = r(p[b]) + "," + r(p[b + 1]) + "," + r(p[b + 2]);
                }
                int min = 0;
                for (int k = 1; k < 3; k++) if (v[k].compareTo(v[min]) < 0) min = k;
                out.add(v[min] + " " + v[(min + 1) % 3] + " " + v[(min + 2) % 3]);
            }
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
        SBOBlockRegistry registry = new SBOBlockRegistry();
        assertTrue(registry.scanAndLoad() > 0);
        BlockRegistry.getInstance().loadFrom(registry);
        SBOBlockBridge bridge = new SBOBlockBridge();
        bridge.initialize(registry);
        Map<BlockType, SBOParseResult> stamped = new LinkedHashMap<>();
        for (BlockType t : STAIRS) stamped.put(t, bridge.getSBODefinition(t));
        StampRendererAPI api = new StampRendererAPI();
        Textures tx = new Textures();
        assertTrue(api.initialize(SboBlockModels.of(stamped), tx, tx) > 0);
        StampCache cache = api.getStampCache();
        StampVariants.registerAll(cache, stamped.keySet());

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
                BlockStamp stamp = key == null ? cache.get(t) : cache.get(t, key);
                assertNotNull(stamp, t + " at " + facing);
                assertEquals(strings(was.get("triangles")), triangles(stamp), t + " climbing " + climb + ": mesh");
                cases++;
            }
        }
        assertEquals(16, cases);
    }
}
