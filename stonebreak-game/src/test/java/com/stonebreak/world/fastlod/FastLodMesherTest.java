package com.stonebreak.world.fastlod;

import com.openmason.engine.voxel.mms.mmsCore.MmsMeshData;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.rendering.textures.BlockTextureArray;
import com.stonebreak.world.generation.features.VegetationGenerator.TreeKind;
import com.stonebreak.world.generation.features.VegetationGenerator.TreeSample;
import com.stonebreak.world.operations.WorldConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Headless mesher invariants: terrain quad/skirt emission (seabed included —
 * submerged cells are regular terrain now), the separate translucent
 * water-sheet mesh and its water.vert flag contract, gradient normals, tree
 * silhouettes, node-border foundation walls, and the exact combined Y bounds
 * carried by {@link FastLodMesher.Result} (they feed per-node frustum
 * culling — wrong bounds cull visible terrain or draw hidden nodes).
 *
 * <p>Geometry counting notes: every cell edge on the node border emits a dark
 * foundation wall below the lower column (crack backing + underground sightline seal), so
 * an L4 node (one cell) always carries 4 foundation quads and an L{n} node
 * carries 4 × cellsPerAxis. Foundation verts are the ones with light == 0.
 */
class FastLodMesherTest {

    private static final int SEA_LEVEL = WorldConfiguration.SEA_LEVEL;
    private static final float SEA_SURFACE_Y = SEA_LEVEL - 0.125f;
    private static final float EPS = 1e-4f;

    private FastLodMesher mesher;

    // These tests pin the per-vertex writer's exact quad structure; the pulled
    // LOD format greedy-merges flat cells and is covered by FastLodPulledParityTest.
    @org.junit.jupiter.api.AfterEach
    void restoreFormat() {
        com.openmason.engine.voxel.mms.mmsCore.MmsVertexFormat.override(
            com.openmason.engine.voxel.mms.mmsCore.MmsVertexFormat.DEFAULT);
    }

    @BeforeEach
    void setUp() {
        com.openmason.engine.voxel.mms.mmsCore.MmsVertexFormat.override(
            com.openmason.engine.voxel.mms.mmsCore.MmsVertexFormat.LEGACY40);
        BlockTextureArray textures = mock(BlockTextureArray.class);
        when(textures.getBlockFaceLayer(any(), anyInt())).thenReturn(7);
        mesher = new FastLodMesher(textures);
    }

    /** L4 data: one dry cell, margin-extended 3x3 heights, single surface block. */
    private static FastLodChunkData l4Data(int[] heights3x3, BlockType surface) {
        return l4Data(heights3x3, surface, com.stonebreak.world.operations.WorldConfiguration.NO_WATER);
    }

    /** As above, with an explicit water level for the one interior cell. */
    private static FastLodChunkData l4Data(int[] heights3x3, BlockType surface, int waterLevel) {
        return new FastLodChunkData(FastLodKey.of(FastLodLevel.L4, 0, 0),
                heights3x3, new int[]{waterLevel}, new BlockType[]{surface}, null);
    }

    private static int[] filled(int len, int value) {
        int[] a = new int[len];
        Arrays.fill(a, value);
        return a;
    }

    private static int countVertsWithLight(MmsMeshData mesh, float lightVal) {
        int n = 0;
        for (float l : mesh.getLightValues()) {
            if (Math.abs(l - lightVal) < EPS) n++;
        }
        return n;
    }

    @Test
    void flatLandCellEmitsFlatQuadPlusBorderFoundations() {
        FastLodMesher.Result result = mesher.build(l4Data(filled(9, (SEA_LEVEL + 6)), BlockType.STONE));
        MmsMeshData mesh = result.mesh();

        // Top quad + 4 border foundation walls (SEA_LEVEL+6 → 0), no skirts, no water.
        assertEquals(20, mesh.getVertexCount());
        assertEquals(30, mesh.getIndexCount());
        assertNull(result.waterMesh(), "dry node has no water sheet");
        // Flat terrain → zero gradient → straight-up normals on the top quad.
        float[] normals = mesh.getVertexNormals();
        for (int v = 0; v < 4; v++) {
            assertEquals(0f, normals[v * 3], EPS);
            assertEquals(1f, normals[v * 3 + 1], EPS);
            assertEquals(0f, normals[v * 3 + 2], EPS);
        }
        assertEquals(4, countVertsWithLight(mesh, 1f), "only the top quad is lit");
        assertEquals(16, countVertsWithLight(mesh, 0f), "4 dark foundation walls");
        for (float w : mesh.getWaterHeightFlags()) assertEquals(0f, w, EPS);
        for (float a : mesh.getAlphaTestFlags()) assertEquals(0f, a, EPS);
        for (float t : mesh.getTranslucentFlags()) assertEquals(0f, t, EPS);
        assertEquals(FastLodMesher.foundationBottom(SEA_LEVEL + 6), result.minY(), EPS, "foundations reach below the column");
        assertEquals((SEA_LEVEL + 6f), result.maxY(), EPS);
    }

    @Test
    void skirtEmittedOnlyTowardLowerNeighbor() {
        // Center at SEA_LEVEL+16; +x margin neighbor at SEA_LEVEL+6; the rest at
        // SEA_LEVEL+16. Heights are relative to sea level so the test holds at any
        // world height.
        // stride=3 layout: index = (ix+1)*3 + (iz+1); +x neighbor = (2)*3 + 1 = 7.
        int[] heights = filled(9, (SEA_LEVEL + 16));
        heights[7] = (SEA_LEVEL + 6);
        FastLodMesher.Result result = mesher.build(l4Data(heights, BlockType.STONE));
        MmsMeshData mesh = result.mesh();

        // Top + one lit skirt + 4 border foundations.
        assertEquals(24, mesh.getVertexCount(), "top quad + one skirt + 4 foundations");
        assertEquals(8, countVertsWithLight(mesh, 1f), "top + exactly one lit skirt");
        // Skirt verts (emitted right after the top quad, indices 4..7) lie on
        // the +x edge plane (x = 16) and span exactly 80 → 70; the foundation
        // continues 70 → 0 separately.
        float[] pos = mesh.getVertexPositions();
        float skirtTop = Float.MIN_VALUE, skirtBottom = Float.MAX_VALUE;
        for (int v = 4; v < 8; v++) {
            assertEquals(16f, pos[v * 3], EPS);
            skirtTop = Math.max(skirtTop, pos[v * 3 + 1]);
            skirtBottom = Math.min(skirtBottom, pos[v * 3 + 1]);
        }
        assertEquals((SEA_LEVEL + 16f), skirtTop, EPS);
        assertEquals((SEA_LEVEL + 6f), skirtBottom, EPS);
        assertEquals(FastLodMesher.foundationBottom(SEA_LEVEL + 6), result.minY(), EPS);
        assertEquals((SEA_LEVEL + 16f), result.maxY(), EPS);
    }

    @Test
    void submergedCellEmitsSeabedTerrainAndWaterSheet() {
        // Fully submerged flat node: the terrain mesh is the SEABED at the
        // real height (textured with the sampled seabed block), and the water
        // surface is a separate translucent sheet mesh at the native water
        // plane, drawn by the dedicated water renderer.
        FastLodMesher.Result result = mesher.build(l4Data(filled(9, (SEA_LEVEL - 14)), BlockType.SAND, SEA_LEVEL));

        MmsMeshData terrain = result.mesh();
        assertEquals(20, terrain.getVertexCount(), "seabed top + 4 foundations, no skirts");
        float[] pos = terrain.getVertexPositions();
        for (int v = 0; v < 4; v++) {
            assertEquals((SEA_LEVEL - 14f), pos[v * 3 + 1], EPS, "seabed sits at the real terrain height");
        }
        // Terrain mesh carries no water flags at all anymore.
        for (float w : terrain.getWaterHeightFlags()) assertEquals(0f, w, EPS);

        MmsMeshData sheet = result.waterMesh();
        assertNotNull(sheet);
        assertEquals(4, sheet.getVertexCount(), "one sheet quad per submerged cell");
        float[] wpos = sheet.getVertexPositions();
        for (int v = 0; v < 4; v++) {
            assertEquals(SEA_SURFACE_Y, wpos[v * 3 + 1], EPS,
                    "sheet must match the native water surface (block base + 0.875)");
        }
        // Combined bounds: sheet above the seabed, foundations down to 0.
        assertEquals(FastLodMesher.foundationBottom(SEA_LEVEL - 14), result.minY(), EPS);
        assertEquals(SEA_SURFACE_Y, result.maxY(), EPS);
    }

    @Test
    void waterSheetFlagsFollowWaterVertContract() {
        // water.vert semantics: flags.x = surface-height fraction (0.875),
        // flags.y = falling (0), flags.w = flow code (0 = still water: an
        // LOD sheet never runs, and 1.0 would decode as a river in octant 7);
        // normals straight up.
        FastLodMesher.Result result = mesher.build(l4Data(filled(9, (SEA_LEVEL - 24)), BlockType.SAND, SEA_LEVEL));
        MmsMeshData sheet = result.waterMesh();
        assertNotNull(sheet);
        // 1/255 tolerance: the flag is a u8 on the GPU in every packed format.
        for (float f : sheet.getWaterHeightFlags()) assertEquals(0.875f, f, 1f / 255f);
        for (float f : sheet.getAlphaTestFlags()) assertEquals(0f, f, EPS);
        for (float f : sheet.getLightValues()) assertEquals(0f, f, EPS);
        float[] normals = sheet.getVertexNormals();
        for (int v = 0; v < 4; v++) {
            assertEquals(1f, normals[v * 3 + 1], EPS);
        }
    }

    @Test
    void waterSheetCarriesTheColumnDepthInTheLayerSlot() {
        // Water is untextured: the layer channel carries how much water stands
        // over the seabed, and the shader hides the bottom with it (see
        // water.frag's MURK_FULL_DEPTH). Near water bakes the same number per
        // cell, so a shore looks the same on both sides of the LOD handover.
        FastLodMesher.Result shallow = mesher.build(l4Data(filled(9, SEA_LEVEL - 3), BlockType.SAND, SEA_LEVEL));
        for (float layer : shallow.waterMesh().getLayerIndices()) {
            assertEquals(3f, layer, EPS, "3 blocks of water over the seabed");
        }

        // Capped, like the near-water mesher's scan: past the cap the shader
        // reads everything as equally deep anyway.
        FastLodMesher.Result abyss = mesher.build(l4Data(filled(9, SEA_LEVEL - 40), BlockType.SAND, SEA_LEVEL));
        for (float layer : abyss.waterMesh().getLayerIndices()) {
            assertEquals(16f, layer, EPS, "deep ocean saturates the baked depth");
        }
    }

    @Test
    void coastalCliffSkirtDescendsToRealSeabed() {
        // Land cliff at SEA_LEVEL+16 dropping into a submerged neighbor at SEA_LEVEL-14:
        // the skirt follows the REAL heights — the seabed is ordinary terrain
        // now, and the neighbor node's water sheet blends over it exactly like
        // native water over a native shore.
        int[] heights = filled(9, (SEA_LEVEL + 16));
        heights[7] = (SEA_LEVEL - 14);   // +x neighbor far below sea level
        FastLodMesher.Result result = mesher.build(l4Data(heights, BlockType.GRASS));
        MmsMeshData mesh = result.mesh();

        assertEquals(24, mesh.getVertexCount(), "top + coastal skirt + 4 foundations");
        assertNull(result.waterMesh(), "the cell itself is dry — no sheet from this node");
        float[] pos = mesh.getVertexPositions();
        float skirtBottom = Float.MAX_VALUE;
        for (int v = 4; v < 8; v++) {
            skirtBottom = Math.min(skirtBottom, pos[v * 3 + 1]);
        }
        assertEquals((SEA_LEVEL - 14f), skirtBottom, EPS);
        assertEquals(FastLodMesher.foundationBottom(SEA_LEVEL - 14), result.minY(), EPS);
    }

    @Test
    void foundationWallsOnlyOnNodeBorderEdges() {
        // L2 (4x4 cells): flat land — no skirts anywhere, so every dark vert
        // belongs to a border foundation. 4 edges × 4 cells = 16 walls; the
        // interior cell edges emit nothing.
        FastLodLevel level = FastLodLevel.L2;
        int[] heights = filled(level.heightCount(), (SEA_LEVEL + 6));
        int[] waterLevels = filled(level.cellCount(), com.stonebreak.world.operations.WorldConfiguration.NO_WATER);
        BlockType[] surface = new BlockType[level.cellCount()];
        Arrays.fill(surface, BlockType.STONE);
        FastLodChunkData data = new FastLodChunkData(
                FastLodKey.of(level, 0, 0), heights, waterLevels, surface, null);

        FastLodMesher.Result result = mesher.build(data);
        MmsMeshData mesh = result.mesh();
        assertEquals((16 + 16) * 4, mesh.getVertexCount(), "16 tops + 16 foundations");
        assertEquals(16 * 4, countVertsWithLight(mesh, 0f));

        // Every foundation wall spans its cell top (SEA_LEVEL+6) down to exactly 0 and
        // sits on the node's outer boundary planes (x/z == 0 or 16).
        float[] pos = mesh.getVertexPositions();
        float[] light = mesh.getLightValues();
        for (int v = 0; v < mesh.getVertexCount(); v++) {
            if (Math.abs(light[v]) > EPS) continue;
            float x = pos[v * 3], y = pos[v * 3 + 1], z = pos[v * 3 + 2];
            assertTrue(y == FastLodMesher.foundationBottom(SEA_LEVEL + 6) || y == (SEA_LEVEL + 6f), "foundation verts at top or bottom, got " + y);
            boolean onBoundary = x == 0f || x == 16f || z == 0f || z == 16f;
            assertTrue(onBoundary, "foundation off the node boundary at " + x + "," + z);
        }
        assertEquals(FastLodMesher.foundationBottom(SEA_LEVEL + 6), result.minY(), EPS);
    }

    @Test
    void topQuadNormalsFollowHeightGradient() {
        // L2 (cellSize=4, 4x4 cells, stride=6) with height rising 4 per cell in
        // +x → slope of exactly 1 block per block. Every corner's central
        // difference gives gx=1, gz=0 → n = normalize(-1, 1, 0). Heights stay
        // above sea level so no water sheet interferes with counting.
        FastLodLevel level = FastLodLevel.L2;
        int[] heights = new int[level.heightCount()];
        for (int hx = 0; hx < level.stride(); hx++) {
            for (int hz = 0; hz < level.stride(); hz++) {
                heights[hx * level.stride() + hz] = (SEA_LEVEL + 16) + 4 * (hx - 1);
            }
        }
        int[] waterLevels = filled(level.cellCount(), com.stonebreak.world.operations.WorldConfiguration.NO_WATER);
        BlockType[] surface = new BlockType[level.cellCount()];
        Arrays.fill(surface, BlockType.STONE);
        FastLodChunkData data = new FastLodChunkData(
                FastLodKey.of(level, 0, 0), heights, waterLevels, surface, null);

        MmsMeshData mesh = mesher.build(data).mesh();
        float expected = (float) (1.0 / Math.sqrt(2.0));
        float[] normals = mesh.getVertexNormals();
        // The slope makes every cell emit a -x skirt too; skirt and foundation
        // normals are axis-aligned so they never match the gradient normal.
        // Count the gradient-normal verts: exactly the 4 corners of every top quad.
        // Tolerance 1e-2: the pulled LOD format stores normals as 8+8-bit
        // octahedral (≈0.005 per component), the per-vertex path is exact.
        int gradientVerts = 0;
        for (int v = 0; v < mesh.getVertexCount(); v++) {
            float nx = normals[v * 3], ny = normals[v * 3 + 1], nz = normals[v * 3 + 2];
            if (Math.abs(ny - expected) < 1e-2f) {
                assertEquals(-expected, nx, 1e-2f);
                assertEquals(0f, nz, 1e-2f);
                gradientVerts++;
            }
        }
        assertEquals(level.cellCount() * 4, gradientVerts,
                "every top-quad vertex carries the slope normal");
    }

    @Test
    void treeSilhouetteEmittedAndBoundsIncludeCanopy() {
        FastLodLevel level = FastLodLevel.L0;
        int[] heights = filled(level.heightCount(), (SEA_LEVEL + 6));
        int[] waterLevels = filled(level.cellCount(), com.stonebreak.world.operations.WorldConfiguration.NO_WATER);
        BlockType[] surface = new BlockType[level.cellCount()];
        Arrays.fill(surface, BlockType.GRASS);
        TreeSample[] trees = new TreeSample[level.cellCount()];
        trees[2 * level.cellsPerAxis() + 3] = new TreeSample(TreeKind.OAK, 4);
        FastLodChunkData data = new FastLodChunkData(
                FastLodKey.of(level, 0, 0), heights, waterLevels, surface, trees);

        FastLodMesher.Result result = mesher.build(data);
        // 256 flat top quads + 15 tree quads (4 trunk + oak crown: radius-2 box with underside 6 + radius-1 cap 5)
        // + 4 × 16 border foundations.
        assertEquals((256 + 15 + 64) * 4, result.mesh().getVertexCount());
        // Oak cap top: ground (SEA_LEVEL+6) + trunk 4 + 2 (FastLodMesher.canopyTiers).
        assertEquals((SEA_LEVEL + 12f), result.maxY(), EPS);
        assertEquals(FastLodMesher.foundationBottom(SEA_LEVEL + 6), result.minY(), EPS);
    }

    /**
     * The sampler decides where trees stand (none on the sea or a river; a cypress in a
     * 1-deep swamp pool), so a tree it gives a submerged cell rises from the cell's bed
     * through the water, as the cypress does in the chunk.
     */
    @Test
    void cypressInASwampPoolRisesFromItsBed() {
        FastLodLevel level = FastLodLevel.L0;
        int bed = SEA_LEVEL + 5;
        int[] heights = filled(level.heightCount(), bed);
        int[] waterLevels = filled(level.cellCount(), bed + 1);
        BlockType[] surface = new BlockType[level.cellCount()];
        Arrays.fill(surface, BlockType.DIRT);
        TreeSample[] trees = new TreeSample[level.cellCount()];
        trees[0] = new TreeSample(TreeKind.CYPRESS, 16);
        FastLodChunkData data = new FastLodChunkData(
                FastLodKey.of(level, 0, 0), heights, waterLevels, surface, trees);

        FastLodMesher.Result result = mesher.build(data);
        assertEquals((256 + 15 + 64) * 4, result.mesh().getVertexCount(),
                "pool-bed tops + one tree (4 trunk + 6 + 5 crown) + border foundations");
        assertEquals(256 * 4, result.waterMesh().getVertexCount(), "full sheet cover");
        // Cypress cap top: bed + trunk 16 + 2 (FastLodMesher.canopyTiers).
        assertEquals(bed + 18f, result.maxY(), EPS);
    }

    @Test
    void boundsMatchHandComputedExtremes() {
        // Mixed terrain: peak SEA_LEVEL+56, submerged valley SEA_LEVEL-34 (seabed +
        // sheet), flat SEA_LEVEL+6 elsewhere.
        // maxY comes from the peak; minY is 0 because every border cell drops
        // a foundation wall to bedrock.
        FastLodLevel level = FastLodLevel.L3;   // 2x2 cells, stride 4
        int[] heights = filled(level.heightCount(), (SEA_LEVEL + 6));
        // Interior cells: (0,0)=SEA_LEVEL+56, (1,1)=SEA_LEVEL-34, others SEA_LEVEL+6.
        heights[(0 + 1) * 4 + (0 + 1)] = (SEA_LEVEL + 56);
        heights[(1 + 1) * 4 + (1 + 1)] = (SEA_LEVEL - 34);
        int[] waterLevels = new int[]{
                com.stonebreak.world.operations.WorldConfiguration.NO_WATER, com.stonebreak.world.operations.WorldConfiguration.NO_WATER,
                com.stonebreak.world.operations.WorldConfiguration.NO_WATER, SEA_LEVEL};
        BlockType[] surface = new BlockType[]{
                BlockType.STONE, BlockType.STONE,
                BlockType.STONE, BlockType.SAND};
        FastLodChunkData data = new FastLodChunkData(
                FastLodKey.of(level, 0, 0), heights, waterLevels, surface, null);

        FastLodMesher.Result result = mesher.build(data);
        assertEquals((SEA_LEVEL + 56f), result.maxY(), EPS);
        assertEquals(FastLodMesher.foundationBottom(SEA_LEVEL - 34), result.minY(), EPS);
        assertNotNull(result.waterMesh(), "one submerged cell → sheet quad");
        assertEquals(4, result.waterMesh().getVertexCount());
        assertTrue(result.mesh().getVertexCount() > 0);
    }

    /**
     * Coarse-level trees (preset-dependent reach): every spot draws a whole tree on its
     * cell's surface — trunk included at every level, so a distant canopy never floats.
     * From L3 the trunk is 2 blocks wide (a 1-block trunk is under a pixel there).
     */
    @Test
    void coarseTreeSpotsDrawWholeTreesStandingOnTheGround() {
        int[] spots = {
            FastLodChunkData.packTreeSpot(3, 3, TreeKind.OAK, 5),
            FastLodChunkData.packTreeSpot(15, 15, TreeKind.PINE, 7),
        };
        for (FastLodLevel level : new FastLodLevel[]{FastLodLevel.L1, FastLodLevel.L2, FastLodLevel.L3}) {
            int[] heights = filled(level.heightCount(), 80);
            BlockType[] surface = new BlockType[level.cellCount()];
            Arrays.fill(surface, BlockType.GRASS);
            int[] dry = filled(level.cellCount(), com.stonebreak.world.operations.WorldConfiguration.NO_WATER);
            FastLodKey key = FastLodKey.of(level, 0, 0, true, true);
            MmsMeshData bare = mesher.build(new FastLodChunkData(key, heights, dry, surface, null, null, null,
                new int[0])).mesh();
            MmsMeshData treed = mesher.build(new FastLodChunkData(key, heights, dry, surface, null, null, null,
                new int[]{spots[0]})).mesh();
            MmsMeshData both = mesher.build(new FastLodChunkData(key, heights, dry, surface, null, null, null,
                spots)).mesh();

            // Near rings (cells <= 2 blocks): stepped crowns - oak 4 trunk + 6 + 5, pine 4 trunk + 6 + 5 + 5.
            // Farther: one crown box each (4 trunk + 5), sized per species, as cheap as the old cube.
            int expected = level.cellSize() <= 2 ? 15 + 20 : 2 * 9;
            assertEquals(expected, (both.getVertexCount() - bare.getVertexCount()) / 4,
                level + ": whole trees, per-species crowns");

            // Trunk of the first tree (column 3,3): the non-alpha quads the tree added.
            float[] p = treed.getVertexPositions();
            float[] alpha = treed.getAlphaTestFlags();
            float minX = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
            int trunkVerts = 0;
            for (int v = bare.getVertexCount(); v < treed.getVertexCount(); v++) {
                if (alpha[v] > 0.5f) continue;
                trunkVerts++;
                minX = Math.min(minX, p[v * 3]);
                maxX = Math.max(maxX, p[v * 3]);
                minY = Math.min(minY, p[v * 3 + 1]);
                maxY = Math.max(maxY, p[v * 3 + 1]);
            }
            int width = level == FastLodLevel.L3 ? 2 : 1;
            assertEquals(16, trunkVerts, level + " trunk present");
            assertEquals(3f, minX, EPS, level + " trunk starts at the tree's column");
            assertEquals(3f + width, maxX, EPS, level + " trunk width");
            assertEquals(80f, minY, EPS, level + " trunk stands on the cell surface");
            assertEquals(85f, maxY, EPS, level + " trunk reaches the canopy (trunk height 5)");
        }
    }

    /**
     * The Shade's dry oak: near rings draw its four limbs with upturned tips (44 quads), coarse rings - where crowns
     * collapse to one box for VRAM - only two crossing limb bars (10), so a dense Shade wood stays cheap far out.
     */
    @Test
    void dryOakLimbsAreDetailedNearAndTwoBarsFarOut() {
        int spot = FastLodChunkData.packTreeSpot(3, 3, TreeKind.DRY_OAK, 5);
        for (FastLodLevel level : new FastLodLevel[]{FastLodLevel.L1, FastLodLevel.L2, FastLodLevel.L3}) {
            int[] heights = filled(level.heightCount(), 80);
            BlockType[] surface = new BlockType[level.cellCount()];
            Arrays.fill(surface, BlockType.DRY_GRASS);
            int[] dry = filled(level.cellCount(), WorldConfiguration.NO_WATER);
            FastLodKey key = FastLodKey.of(level, 0, 0, true, true);
            MmsMeshData bare = mesher.build(new FastLodChunkData(key, heights, dry, surface, null, null, null,
                new int[0])).mesh();
            MmsMeshData treed = mesher.build(new FastLodChunkData(key, heights, dry, surface, null, null, null,
                new int[]{spot})).mesh();
            // near: 4 trunk + 6 clump (closed underside) + 4 x (6 limb + 5 tip); far: 4 trunk + 5 clump + 2 x 5 bars
            int expected = level.cellSize() <= 2 ? 4 + 6 + 44 : 4 + 5 + 10;
            assertEquals(expected, (treed.getVertexCount() - bare.getVertexCount()) / 4, level + " dry oak quads");
        }
    }

    /** The per-species crowns follow the native trees' proportions (features.cpp) for every shipped trunk height. */
    @Test
    void crownsFollowEachSpeciesShape() {
        for (int h = 3; h <= 25; h++) {
            for (TreeKind kind : TreeKind.values()) {
                int[] t = FastLodMesher.canopyTiers(kind, h);
                assertEquals(0, t.length % 3);
                for (int i = 0; i < t.length; i += 3) {
                    assertTrue(t[i + 2] > t[i + 1], kind + " h" + h + ": tier " + i / 3 + " has height");
                    if (i > 0) {
                        assertTrue(t[i] <= t[i - 3], kind + ": tiers narrow upward");
                        assertEquals(t[i - 1], t[i + 1], kind + ": tiers stack without gaps");
                    }
                }
                assertTrue(t[t.length - 1] >= h, kind + " h" + h + ": the crown reaches the trunk top");
            }
        }
        // The widest crowns match the generator: elm ~7 wide, oak / pine / cypress 5 wide.
        assertEquals(3, FastLodMesher.canopyTiers(TreeKind.ELM, 9)[0]);
        assertEquals(2, FastLodMesher.canopyTiers(TreeKind.OAK, 5)[0]);
        assertEquals(2, FastLodMesher.canopyTiers(TreeKind.PINE, 8)[0]);
        // A cypress's pads cover the upper 65% of its trunk instead of a cube on top.
        int[] cypress = FastLodMesher.canopyTiers(TreeKind.CYPRESS, 20);
        assertEquals(20 - 13, cypress[1]);
    }
}
