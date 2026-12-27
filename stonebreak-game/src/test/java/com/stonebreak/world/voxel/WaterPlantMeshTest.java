package com.stonebreak.world.voxel;

import com.openmason.engine.voxel.stamp.StampMeshProcessor;
import com.openmason.engine.voxel.stamp.StampMeshProcessor.BlockStamp;
import com.openmason.engine.voxel.stamp.render.StampCache;
import com.openmason.engine.voxel.world.CubeWorld;
import com.openmason.engine.voxel.world.CubeWorld.ModelQuad;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.multipart.MultipartRegistry;
import com.stonebreak.blocks.multipart.MultipartShape;
import com.stonebreak.format.sbo.SBOParser;
import com.stonebreak.gameplay.MultipartData;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The shipped seaweed and kelp SBOs as the world draws it: which piece a cell shows and the sway marks. */
class WaterPlantMeshTest {

    private static StampCache bake(BlockType plant, String sbo) throws Exception {
        StampCache cache = new StampCache();
        assertTrue(new StampMeshProcessor().process(plant,
                com.stonebreak.rendering.sbo.SboBlockModels.of(
                        new SBOParser().parse(Path.of("src/main/resources/sbo/blocks/" + sbo))),
                (block, face) -> new float[]{0f, 0f, 1f, 1f}, (block, face) -> face, cache));
        return cache;
    }

    private static String piece(BlockType plant, boolean above, boolean below) {
        MultipartShape shape = MultipartRegistry.of(plant);
        assertNotNull(shape);
        int mask = 0;
        for (int a = 0; a < shape.atomCount(); a++) {
            boolean same = shape.atomSide(a) == MultipartData.Side.UP ? above : below;
            mask |= same ? 1 << a : 0;
        }
        String found = null;
        for (int p = 0; p < shape.parts().size(); p++) {
            if ((mask & shape.partCare(p)) == shape.partWant(p)) {
                assertEquals(null, found, "one piece per cell");
                found = shape.parts().get(p).state();
            }
        }
        return found;
    }

    @Test
    void theNeighboursChooseThePieceAndItsBend() {
        assertEquals("Tip", piece(BlockType.SEAWEED, false, false));
        assertEquals("Upper_Tip", piece(BlockType.SEAWEED, false, true));
        assertEquals("Base", piece(BlockType.SEAWEED, true, false));
        assertEquals("Stem", piece(BlockType.SEAWEED, true, true));
        assertEquals("Sprout", piece(BlockType.KELP, false, false), "just planted");
        assertEquals("Upper_Tip", piece(BlockType.KELP, false, true));
        assertEquals("Base", piece(BlockType.KELP, true, false));
        assertEquals("Stem", piece(BlockType.KELP, true, true));
        assertEquals(PlantSway.Bend.ROOTED, PlantSway.ofWaterPlant("Sprout"));
        assertEquals(PlantSway.Bend.ROOTED, PlantSway.ofWaterPlant("Tip"));
        assertEquals(PlantSway.Bend.ROOTED, PlantSway.ofWaterPlant("Base"));
        assertEquals(PlantSway.Bend.MIDDLE, PlantSway.ofWaterPlant("Stem"));
        assertEquals(PlantSway.Bend.END, PlantSway.ofWaterPlant("Upper_Tip"));
    }

    @Test
    void aMarkMovesNoTexelAndSurvivesTheVertexFormat() throws Exception {
        assertMarksHold(BlockType.SEAWEED, "SB_Seaweed.sbo");
        assertMarksHold(BlockType.KELP, "SB_Kelp.sbo");
    }

    private static void assertMarksHold(BlockType plant, String sbo) throws Exception {
        BlockStamp stamp = bake(plant, sbo).get(plant);
        List<ModelQuad> plain = CubeRenderAssets.quads(stamp, plant, false);
        assertTrue(!plain.isEmpty());
        for (PlantSway.Bend bend : PlantSway.Bend.values()) {
            List<ModelQuad> marked = PlantSway.mark(plain, bend);
            for (int q = 0; q < plain.size(); q++) {
                assertEquals(CubeWorld.CULL_NEVER, marked.get(q).cullFace());
                for (int c = 0; c < 4; c++) {
                    float u = plain.get(q).uv()[2 * c], m = marked.get(q).uv()[2 * c];
                    float v = marked.get(q).uv()[2 * c + 1], y = plain.get(q).pos()[3 * c + 1];
                    float stored = Float.float16ToFloat(Float.floatToFloat16(m)); // COMPACT20 keeps half floats
                    assertEquals(bend.ordinal(), (int) Math.floor((stored - PlantSway.MARK) / 2f));
                    assertEquals(u, stored - PlantSway.MARK - 2f * bend.ordinal(), 0f);
                    assertEquals(y > 0.5f, v < 0.5f, "the shader tells the upper edge by v");
                }
            }
        }
    }
}
