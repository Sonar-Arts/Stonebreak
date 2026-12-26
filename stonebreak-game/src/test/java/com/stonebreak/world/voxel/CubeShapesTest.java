package com.stonebreak.world.voxel;

import com.openmason.engine.voxel.stamp.StampMeshProcessor;
import com.openmason.engine.voxel.stamp.render.StampCache;
import com.openmason.engine.voxel.world.CendaVoxelWorld;
import com.openmason.engine.voxel.world.CubeWorld;
import com.stonebreak.blocks.BlockFacing;
import com.stonebreak.blocks.BlockRenderState;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.multipart.MultipartRegistry;
import com.stonebreak.blocks.multipart.MultipartShape;
import com.stonebreak.blocks.stairs.StairState;
import com.stonebreak.format.sbo.SBOParser;
import com.stonebreak.gameplay.MultipartData;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The shipped {@code multipart} tables on the native mesher ({@link CubeShapes}, {@code cv_shape_*}), through the same
 * definition code the renderer runs ({@link CubeRenderAssets#defineShapes}) on stamps baked from the shipped SBOs:
 * the rounded leaves draw exactly the procedural shape they replaced (triangle counts per neighbour combination), and
 * the spiked wall's native mask is the mask its collision ({@link MultipartShape#evaluate}) computes, at every facing.
 */
class CubeShapesTest {

    /**
     * Leaf triangles per combination, indexed by the EXPOSED-side mask (bit = side: up, down, north, south, east,
     * west; exposed = neighbour is not a full cube). 0 = a plain cube (the cube path, no model).
     */
    private static final int[] TRIANGLES = {
            0, 0, 0, 0, 0, 36, 36, 52, 0, 36, 36, 52, 0, 52, 52, 76,
            0, 36, 36, 52, 36, 60, 60, 84, 36, 60, 60, 84, 52, 84, 84, 116,
            0, 36, 36, 52, 36, 60, 60, 84, 36, 60, 60, 84, 52, 84, 84, 116,
            0, 52, 52, 76, 52, 84, 84, 116, 52, 84, 84, 116, 76, 116, 116, 156};

    private static final int AIR = BlockType.AIR.getId();

    private static StampCache bake(BlockType type, String sbo) throws Exception {
        StampCache cache = new StampCache();
        assertTrue(new StampMeshProcessor().process(type,
                com.stonebreak.rendering.sbo.SboBlockModels.of(
                        new SBOParser().parse(Path.of("src/main/resources/sbo/blocks/" + sbo + ".sbo"))),
                (block, face) -> new float[]{0f, 0f, 1f, 1f}, (block, face) -> face, cache));
        return cache;
    }

    private static CubeWorld world() {
        assumeTrue(CendaVoxelWorld.isAvailable() && CendaVoxelWorld.hasMesher(),
                () -> "Cenda voxel world unavailable: " + CendaVoxelWorld.unavailableReason());
        CubeWorld w = CubeWorld.create(-64, 64, AIR, null);
        StonebreakBlockTable.apply(w);
        assertTrue(w.createCube(0, 0, 0, AIR));
        return w;
    }

    @Test
    void everyLeafRoundsExactlyWhereTwoExposedSidesMeet() throws Exception {
        String[][] leaves = {{"LEAVES", "SB_Leaves"}, {"PINE_LEAVES", "SB_Pine_Leaves"},
                {"ELM_LEAVES", "SB_Elm_Leaves"}, {"CYPRESS_LEAVES", "SB_Cypress_Leaves"},
                {"DRY_OAK_LEAVES", "SB_Dry_Oak_Leaves"}};
        for (String[] pair : leaves) {
            try (CubeWorld w = world()) {
                checkLeaf(w, BlockType.valueOf(pair[0]), bake(BlockType.valueOf(pair[0]), pair[1]));
            }
        }
    }

    private static void checkLeaf(CubeWorld w, BlockType leaves, StampCache cache) {
        MultipartShape shape = MultipartRegistry.of(leaves);
        assertNotNull(shape, leaves + " must carry a multipart table");
        assertFalse(shape.hasBoxes(), "leaves keep their full-cube collision");
        int[] next = {1};
        List<CubeShapes.Bound> bound = CubeRenderAssets.defineShapes(w, cache, () -> next[0]++, t -> true, t -> false,
                List.of(shape));
        assertEquals(1, bound.size());
        CubeShapes.Bound b = bound.getFirst();
        assertTrue(b.cosmetic(), "a cube block's shape is cosmetic");
        assertTrue(b.cubeModel() >= 0, "the 'Cube' part is the plain cube");
        CubeShapes.bindAll(w, bound, true, new BlockStateRegistry());

        for (int mask = 0; mask < 64; mask++) {
            int exposed = ~mask & 63; // a mask bit is set when that side's neighbour IS a full cube
            String where = leaves + " exposed=" + Integer.toBinaryString(exposed);
            w.set(5, 5, 5, leaves.getId());
            for (MultipartData.Side side : List.of(MultipartData.Side.UP, MultipartData.Side.DOWN,
                    MultipartData.Side.NORTH, MultipartData.Side.SOUTH, MultipartData.Side.EAST, MultipartData.Side.WEST)) {
                int bit = 1 << side.ordinal();
                w.set(5 + side.dx, 5 + side.dy, 5 + side.dz, (mask & bit) != 0 ? BlockType.STONE.getId() : AIR);
            }
            CubeWorld.ShapeCell cell = w.shapeCell(5, 5, 5);
            assertEquals(mask, cell.mask(), where + ": atoms in side order");
            if (TRIANGLES[exposed] == 0) {
                assertFalse(cell.drawsModel(), where + ": a plain cube");
                continue;
            }
            assertTrue(cell.drawsModel(), where + ": rounded");
            List<CubeWorld.ModelQuad> quads = w.shapeQuads(b.shapeId(), 0, mask);
            int triangles = 0;
            for (CubeWorld.ModelQuad q : quads) {
                boolean degenerate = q.pos()[6] == q.pos()[9] && q.pos()[7] == q.pos()[10] && q.pos()[8] == q.pos()[11];
                triangles += degenerate ? 1 : 2;
                for (float c : q.pos()) {
                    assertTrue(c >= -1e-5f && c <= 1 + 1e-5f, where + ": vertex outside the cell");
                }
            }
            assertEquals(TRIANGLES[exposed], triangles, where);
        }

        // Cosmetic Shapes off: the cosmetic shape is unbound, the leaf is its cube again.
        CubeShapes.bindAll(w, bound, false, new BlockStateRegistry());
        assertEquals(-1, w.shapeCell(5, 5, 5).shapeId());
    }

    /** Hot reload installs the block models again: no more model ids, and a cell draws what it drew. */
    @Test
    void installingTheModelsAgainChangesNothing() throws Exception {
        BlockType wall = BlockType.PALISADE;
        try (CubeWorld w = world()) {
            BlockStateRegistry states = new BlockStateRegistry();
            StampCache cache = bake(wall, "SB_Palisade");
            CubeRenderAssets.attach(w, states);
            try {
                CubeRenderAssets.setEmitter(new com.openmason.engine.voxel.stamp.render.StampEmitter(cache, null));
                int models = CubeRenderAssets.modelsDefined(w);
                assertTrue(models > 0);
                w.set(5, 5, 5, wall.getId());
                w.set(6, 5, 5, wall.getId());
                CubeWorld.ShapeCell before = w.shapeCell(5, 5, 5);
                CubeRenderAssets.setEmitter(new com.openmason.engine.voxel.stamp.render.StampEmitter(cache, null));
                assertEquals(models, CubeRenderAssets.modelsDefined(w));
                assertEquals(before, w.shapeCell(5, 5, 5));
            } finally {
                CubeRenderAssets.detach(w);
                CubeRenderAssets.forgetEmitter();
            }
        }
    }

    @Test
    void wallMasksMatchItsCollisionAtEveryFacing() throws Exception {
        BlockType wall = BlockType.PALISADE;
        MultipartShape shape = MultipartRegistry.of(wall);
        assertNotNull(shape, "the spiked wall carries a multipart table");
        try (CubeWorld w = world()) {
            int[] next = {1};
            List<CubeShapes.Bound> bound = CubeRenderAssets.defineShapes(w, bake(wall, "SB_Palisade"), () -> next[0]++,
                    t -> false, t -> false, List.of(shape));
            assertEquals(1, bound.size());
            assertFalse(bound.getFirst().cosmetic(), "a non-cube block's shape is its real form");
            BlockStateRegistry states = new BlockStateRegistry();
            String[] names = new String[4];
            for (com.openmason.engine.model.Facing facing : com.openmason.engine.model.Facing.values()) {
                names[facing.quarterTurns()] =
                        BlockRenderState.meshVariantKey(BlockFacing.stateStringFor(wall, facing));
                states.idOf(names[facing.quarterTurns()]);
            }
            CubeShapes.bindAll(w, bound, false, states); // bound even with Cosmetic Shapes off

            Random random = new Random(7);
            int[] pick = {AIR, wall.getId(), BlockType.STONE.getId()};
            for (int trial = 0; trial < 400; trial++) {
                for (int dz = -1; dz <= 1; dz++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        w.set(8 + dx, 8, 8 + dz, pick[random.nextInt(pick.length)]);
                    }
                }
                w.set(8, 8, 8, wall.getId());
                int turns = random.nextInt(5) - 1; // -1: no state (the fallback: as the wall's state reads with none)
                w.setLayer(VoxelLayers.STATE, 8, 8, 8, turns < 0 ? 0 : states.find(names[turns]));
                int fallback = com.stonebreak.blocks.BlockFacing.quarterTurns(wall, null);
                int expected = shape.evaluate((x, y, z) -> BlockType.getById(w.get(x, y, z)), 8, 8, 8,
                        turns < 0 ? fallback : turns);
                CubeWorld.ShapeCell cell = w.shapeCell(8, 8, 8);
                String where = "trial " + trial + " turns " + turns;
                assertTrue(cell.drawsModel(), where);
                assertEquals(turns < 0 ? fallback : turns, cell.quarterTurns(), where);
                assertEquals(expected, cell.mask(), where);
            }
        }
    }

    @Test
    void facingStatesTurnAsTheirStampsDo() {
        for (com.openmason.engine.model.Facing facing : com.openmason.engine.model.Facing.values()) {
            String name = BlockRenderState.meshVariantKey(BlockFacing.stateStringFor(BlockType.PALISADE, facing));
            assertEquals(facing.quarterTurns(), CubeShapes.turnsOf(BlockType.PALISADE, name));
        }
        assertEquals(-1, CubeShapes.turnsOf(BlockType.PALISADE, "Round_UN"));
    }
}
