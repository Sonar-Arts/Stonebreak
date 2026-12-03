package com.stonebreak.world.fastlod;

import com.openmason.engine.voxel.mms.mmsCore.MmsLodQuadCodec;
import com.openmason.engine.voxel.mms.mmsCore.MmsMeshData;
import com.openmason.engine.voxel.mms.mmsCore.MmsQuadMeshBuilder;
import com.openmason.engine.voxel.mms.mmsCore.MmsVertexFormat;
import com.openmason.engine.voxel.mms.mmsCore.MmsWaterQuadCodec;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.rendering.textures.BlockTextureArray;
import com.stonebreak.world.generation.TerrainGenerator;
import com.stonebreak.world.generation.features.VegetationGenerator.TreeSample;
import com.stonebreak.world.operations.WorldConfiguration;

import java.util.Arrays;

/**
 * Builds the coarse meshes for one {@link FastLodChunkData}: an opaque
 * terrain mesh and, when any cell is submerged, a separate translucent water
 * mesh drawn by the dedicated {@code WaterRenderer} (same shader as native
 * water, so the near/far water handover has no seam by construction).
 *
 * <p><b>Terrain mesh.</b> Every cell — land or seabed — emits one top quad at
 * its REAL terrain height plus up to four skirts facing lower neighbour
 * cells; submerged cells use their sampled seabed block (serializer v2), so
 * the ocean floor renders under the water sheet exactly like native chunks.
 * At the finest level ({@link FastLodLevel#L0}) dry cells additionally emit a
 * low-poly tree silhouette when they carry a tree sample. Textures come from
 * the {@link BlockTextureArray} with a per-vertex layer index; UVs tile the
 * layer once per block on the block grid (issue #234), so distant terrain
 * keeps native texel density instead of stretching one tile over a cell.
 *
 * <p>Land top quads carry per-vertex normals derived from the height-field
 * gradient (central difference over the margin-extended heights), so distant
 * hills receive real sun diffuse instead of reading as flat-lit plateaus. The
 * corner normals are shared between adjacent cells, giving smooth shading
 * across cells and — because the margin samples the neighbouring chunk's
 * terrain — approximately across chunk borders too.
 *
 * <p>Cells on the node's border additionally emit dark "foundation" walls
 * descending below the lower column on the border-facing edge, below the lit skirt (or flush
 * with the cell top when no skirt is emitted). Neighbouring nodes at other
 * LOD levels sample the terrain at a different stride, so their border
 * geometry never matches exactly — T-junction pinholes and small height
 * mismatches otherwise open sky-colored cracks along every level boundary.
 * The walls also seal the node from the side below ground: sightlines that
 * leave the native chunk disk through a cave or tunnel hit a dark wall
 * instead of showing sky through terrain that only exists as a surface sheet.
 *
 * <p><b>Water mesh.</b> One flat sheet quad per submerged cell at
 * {@code waterLevel - 0.125} — the same plane native water surfaces occupy at
 * that water level (sea, river or lake alike; the ocean is one case of a
 * per-cell water level, not a separate rule). Its vertex flags follow the
 * water-mesh semantics documented in {@code shaders/water/water.vert}:
 * flags.x = surface-height fraction (0.875), flags.y = falling (0), flags.w =
 * river flow code (0 = still water — an LOD sheet never runs; 1.0 would read
 * as a river in octant 7). Because the sheet is rendered by the same water shader over a
 * real LOD seabed, fresnel transparency, waves, specular and fog are all
 * continuous with native water.
 */
public final class FastLodMesher {

    /**
     * Native water tops sit at blockBase + 0.875 (see shaders/water/water.vert);
     * worldgen fills water below a column's water level, so the visible surface
     * is {@code waterLevel - 1 + 0.875}. The LOD sheet uses the same height,
     * per cell rather than a single global plane — see {@link
     * FastLodChunkData#waterLevelAt}.
     */
    /**
     * Cap on the water-column depth baked into a sheet, matching the near-water
     * mesher's ({@code MmsCcoAdapter.MAX_WATER_DEPTH}). The shader saturates at
     * 12 blocks, and capping keeps deep ocean cells identical so the greedy
     * merge below can still fold them into one rectangle.
     */
    private static final int MAX_WATER_DEPTH = 16;

    private static final float WATER_SURFACE_OFFSET = -0.125f;
    /** Surface-height fraction baked into water sheet flags (water.vert). */
    private static final float WATER_SURFACE_FRACTION = 0.875f;

    private static final int TOP_QUAD            = 1;
    /** Four edges, each a wall of up to three strata bands (see {@link #forEachBand}). */
    private static final int MAX_SKIRTS_PER_CELL = 4 * 3;
    /** Dev A/B: {@code -Dstonebreak.fastlod.legacyTrees=true} draws the old single-cube crowns. */
    private static final boolean LEGACY_TREES = Boolean.getBoolean("stonebreak.fastlod.legacyTrees");
    private static final int TREE_QUADS_PER_CELL = 20;  // 4 trunk + up to 16 canopy (pine: 6 + 5 + 5)
    /** Floor + four inward walls of up to three bands, and three more rim tops than the one top they replace. */
    private static final int NOTCH_QUADS_PER_CELL = 1 + 4 * 3 + 3;

    /**
     * Deepest a cave-mouth notch is allowed to be cut, in blocks. A ravine floor can sit 60
     * blocks under the rim; drawn at full depth inside one coarse cell that reads as a
     * needle-thin shaft rather than an opening, and it drags the node's Y bounds (and so its
     * frustum box) down with it. The mouth is the part you can see from the LOD ring anyway.
     */
    private static final int MAX_NOTCH_DEPTH = 24;
    /**
     * Fraction of the cell the notch may span. The upper bound is what keeps this from
     * degenerating into "lower the whole cell": a rim always survives, so a cell with an
     * opening still reads as ground with a hole in it rather than as a pit. The lower bound
     * keeps a notch from shrinking below the point of being visible at range.
     */
    private static final float MIN_NOTCH_FRACTION = 0.30f;
    private static final float MAX_NOTCH_FRACTION = 0.80f;

    /**
     * Per-vertex light for foundation walls (flags.w). They are only ever
     * visible through border cracks and underground sightlines, so they shade
     * to the world shader's light floor — dark crevice/cave rock, never a
     * bright sunlit face where sky used to leak through.
     */
    private static final float FOUNDATION_LIGHT = 0.0f;


    private final BlockTextureArray textureArray;

    public FastLodMesher(BlockTextureArray textureArray) {
        this.textureArray = textureArray;
    }

    /**
     * Terrain mesh, optional water-sheet mesh ({@code null} when the node has
     * no submerged cells), and the exact combined vertex Y bounds — tracked
     * while quads are written (skirts, foundations, sheets and tree canopies
     * included) so per-node frustum culling can never drift out of sync with
     * the geometry.
     */
    public record Result(MmsMeshData mesh, MmsMeshData waterMesh, float minY, float maxY) {
        public static Result empty() {
            return new Result(MmsMeshData.empty(), null, 0f, 0f);
        }
    }

    public Result build(FastLodChunkData data) {
        FastLodLevel level = data.level();
        int cellSize     = level.cellSize();
        int cellsPerAxis = level.cellsPerAxis();

        boolean notches = data.hasOpenings();
        int maxQuadsPerCell = TOP_QUAD + MAX_SKIRTS_PER_CELL
                + (notches ? NOTCH_QUADS_PER_CELL : 0);
        // Trees are counted, not reserved per cell (2026-11-20): an L0 node used to size its quad buffers for a
        // tree in each of its 256 cells (~1.3 trees per chunk on average) - allocation that was never written.
        int cellTrees = 0;
        if (level.emitsTrees()) {
            for (int ix = 0; ix < cellsPerAxis; ix++) {
                for (int iz = 0; iz < cellsPerAxis; iz++) {
                    if (data.treeAt(ix, iz) != null) cellTrees++;
                }
            }
        }
        // Foundations are bounded by the node's border-edge count, NOT per
        // cell: at L4 the single cell owns all four border edges (a per-cell
        // constant would under-allocate there and overflow the arrays).
        int maxFoundations = 4 * cellsPerAxis;
        int[] treeSpots = data.treeSpots();
        int maxQuads   = cellsPerAxis * cellsPerAxis * maxQuadsPerCell + maxFoundations
                + (cellTrees + (treeSpots == null ? 0 : treeSpots.length)) * TREE_QUADS_PER_CELL;
        int maxVerts   = maxQuads * 4;
        int maxIndices = maxQuads * 6;

        // Pulled LOD quads (the default QUAD16 format): 16 bytes per quad relative to the LOD region origin
        // (MmsLodQuadCodec) instead of 4 x 20-byte vertices + indices. The per-vertex arrays exist only for the
        // legacy / compact formats: allocated per node regardless, they were a third of a session's Java garbage
        // (2026-11-20, JFR) and never written.
        boolean pulledFormat = MmsVertexFormat.active().pulled();
        int maxWaterQuads = cellsPerAxis * cellsPerAxis;   // water sheet: at most one quad per cell
        float[] positions = null, texCoords = null, normals = null, waterFlags = null, alphaFlags = null,
                translucentFlags = null, lightValues = null, layerIndices = null;
        int[] indices = null;
        float[] wPositions = null, wTexCoords = null, wNormals = null, wSurfaceFlags = null, wFallingFlags = null,
                wSourceFlags = null, wLight = null, wLayers = null;
        int[] wIndices = null;
        QuadWriter w;
        QuadWriter ww;
        LodQuadWriter pulled = null;
        LodWaterWriter pulledWater = null;
        if (pulledFormat) {
            pulled = new LodQuadWriter(maxQuads,
                com.stonebreak.rendering.gameWorld.fastlod.FastLodRegionBatcher.regionOrigin(data.chunkX()),
                com.stonebreak.rendering.gameWorld.fastlod.FastLodRegionBatcher.regionOrigin(data.chunkZ()),
                cellsPerAxis, cellSize,
                data.chunkX() * WorldConfiguration.CHUNK_SIZE, data.chunkZ() * WorldConfiguration.CHUNK_SIZE);
            pulledWater = new LodWaterWriter(maxWaterQuads,
                com.stonebreak.rendering.gameWorld.fastlod.FastLodRegionBatcher.regionOrigin(data.chunkX()),
                com.stonebreak.rendering.gameWorld.fastlod.FastLodRegionBatcher.regionOrigin(data.chunkZ()),
                cellsPerAxis, cellSize,
                data.chunkX() * WorldConfiguration.CHUNK_SIZE, data.chunkZ() * WorldConfiguration.CHUNK_SIZE);
            w = pulled;
            ww = pulledWater;
        } else {
            positions        = new float[maxVerts * 3];
            texCoords        = new float[maxVerts * 2];
            normals          = new float[maxVerts * 3];
            waterFlags       = new float[maxVerts];
            alphaFlags       = new float[maxVerts];
            translucentFlags = new float[maxVerts];
            lightValues      = new float[maxVerts];
            layerIndices     = new float[maxVerts];
            indices          = new int[maxIndices];
            w = new QuadWriter(positions, texCoords, normals,
                    waterFlags, alphaFlags, translucentFlags, lightValues, layerIndices, indices);
            // (only the vertex writer carries the UV base: the pulled writer never had it set)
            w.uvBaseX = data.chunkX() * WorldConfiguration.CHUNK_SIZE;
            w.uvBaseZ = data.chunkZ() * WorldConfiguration.CHUNK_SIZE;
            wPositions    = new float[maxWaterQuads * 4 * 3];
            wTexCoords    = new float[maxWaterQuads * 4 * 2];
            wNormals      = new float[maxWaterQuads * 4 * 3];
            wSurfaceFlags = new float[maxWaterQuads * 4];
            wFallingFlags = new float[maxWaterQuads * 4];
            wSourceFlags  = new float[maxWaterQuads * 4];
            wLight        = new float[maxWaterQuads * 4];
            wLayers       = new float[maxWaterQuads * 4];
            wIndices      = new int[maxWaterQuads * 6];
            ww = new QuadWriter(wPositions, wTexCoords, wNormals,
                    wSurfaceFlags, wFallingFlags, wSourceFlags, wLight, wLayers, wIndices);
        }

        // Height-gradient normals shared at cell corners ((cellsPerAxis+1)² grid).
        float[] cornerNormals = computeCornerNormals(data, cellsPerAxis, cellSize);

        int baseX = data.chunkX() * WorldConfiguration.CHUNK_SIZE;
        int baseZ = data.chunkZ() * WorldConfiguration.CHUNK_SIZE;

        for (int ix = 0; ix < cellsPerAxis; ix++) {
            for (int iz = 0; iz < cellsPerAxis; iz++) {
                BlockType surface = data.surfaceAt(ix, iz);
                int terrainH = data.heightAt(ix, iz);
                int waterLevel = data.waterLevelAt(ix, iz);
                boolean submerged = waterLevel > terrainH;

                float wx = baseX + ix * cellSize;
                float wz = baseZ + iz * cellSize;

                // A cave mouth in the cell: a block-aligned square the top is cut around.
                int floor = TerrainGenerator.NO_OPENING;
                int[] notch = null;
                if (notches) {
                    floor = data.openingFloorAt(ix, iz);
                    if (floor != TerrainGenerator.NO_OPENING && floor < terrainH) {
                        notch = notchSquare(cellSize, data.openingCoverageAt(ix, iz));
                    }
                }

                // Terrain top at the REAL height — the seabed under water.
                int topLayer = textureArray.getBlockFaceLayer(surface, BlockType.Face.TOP.getIndex());
                if (notch == null) {
                    w.topQuadSmooth(wx, terrainH, wz, cellSize, topLayer,
                            cornerNormals, ix, iz, cellsPerAxis);
                } else {
                    emitRimTop(w, wx, wz, cellSize, terrainH, topLayer, notch);
                }

                int last = cellsPerAxis - 1;
                emitSideQuads(w, data, ix, iz, +1, 0, surface, terrainH, wx, wz, cellSize, ix == last);
                emitSideQuads(w, data, ix, iz, -1, 0, surface, terrainH, wx, wz, cellSize, ix == 0);
                emitSideQuads(w, data, ix, iz, 0, +1, surface, terrainH, wx, wz, cellSize, iz == last);
                emitSideQuads(w, data, ix, iz, 0, -1, surface, terrainH, wx, wz, cellSize, iz == 0);

                if (submerged) {
                    // Water sheet quad. Flag semantics per water.vert:
                    // x = surface-height fraction, y = falling, w = flow code (0 = still).
                    // The layer slot carries the water-column depth in blocks
                    // (water is untextured); near water bakes the same number
                    // per cell, so the seabed fades identically on both sides
                    // of the LOD handover.
                    float waterSurfaceY = waterLevel + WATER_SURFACE_OFFSET;
                    ww.topQuadFlat(wx, waterSurfaceY, wz, cellSize,
                            Math.min(waterLevel - terrainH, MAX_WATER_DEPTH), WATER_SURFACE_FRACTION);
                }

                if (notch != null) {
                    emitCaveNotch(w, wx, wz, notch, terrainH, floor, surface);
                    // A flooded mouth (a cliffed coast's cove, moat or wave notch cut below the sea): the sea
                    // stands in it up to its level, so the notch shows water, not a dry pit under the sea. A
                    // submerged cell's own sheet already covers its notch.
                    int mouthWater = data.openingWaterAt(ix, iz);
                    int notchFloor = notchFloorY(terrainH, floor);
                    if (!submerged && mouthWater != WorldConfiguration.NO_WATER && mouthWater > notchFloor) {
                        ww.notchSheet(wx + notch[0], mouthWater + WATER_SURFACE_OFFSET, wz + notch[0], notch[1],
                                Math.min(mouthWater - notchFloor, MAX_WATER_DEPTH), WATER_SURFACE_FRACTION);
                    }
                }

                // The sampler only gives a submerged cell a tree where one stands in the
                // water: a cypress rooted on a swamp pool's bed.
                if (level.emitsTrees()) {
                    TreeSample tree = data.treeAt(ix, iz);
                    if (tree != null) {
                        emitTree(w, wx, wz, terrainH, tree.kind(), tree.trunkHeight(), 1, true);
                    }
                }
            }
        }

        // Coarse-level trees (preset-dependent reach, see FastLodQuality.drawsTrees): each
        // stands at its own column on its cell's surface, trunk included. From L3 (ULTRA
        // only, 1024+ blocks) a 1-block trunk is under a pixel wide, so it is drawn 2 wide.
        if (treeSpots != null) {
            int trunkWidth = cellSize >= 8 ? 2 : 1;
            for (int spot : treeSpots) {
                int lx = FastLodChunkData.spotX(spot);
                int lz = FastLodChunkData.spotZ(spot);
                // Spots are only ever probed on dry cells and 1-deep swamp pools (cypress).
                int terrainH = data.heightAt(lx / cellSize, lz / cellSize);
                emitTree(w, baseX + lx, baseZ + lz, terrainH, FastLodChunkData.spotKind(spot),
                        FastLodChunkData.spotTrunk(spot), trunkWidth, cellSize <= 2);
            }
        }

        if (w.idxCount == 0 && ww.idxCount == 0
                && (pulled == null || !pulled.hasPending())
                && (pulledWater == null || !pulledWater.hasPending())) {
            return Result.empty();
        }
        if (pulled != null) {
            MmsMeshData pulledMesh = pulled.build();
            MmsMeshData waterOut = null;
            float pMinY = pulled.minY, pMaxY = pulled.maxY;
            if (pulledWater.hasPending()) {
                waterOut = pulledWater.build();
                pMinY = Math.min(pMinY, pulledWater.minY);
                pMaxY = Math.max(pMaxY, pulledWater.maxY);
            }
            return new Result(pulledMesh, waterOut, pMinY, pMaxY);
        }

        MmsMeshData mesh = new MmsMeshData(
                Arrays.copyOf(positions, w.vertCount * 3),
                Arrays.copyOf(texCoords, w.vertCount * 2),
                Arrays.copyOf(normals, w.vertCount * 3),
                Arrays.copyOf(waterFlags, w.vertCount),
                Arrays.copyOf(alphaFlags, w.vertCount),
                Arrays.copyOf(translucentFlags, w.vertCount),
                Arrays.copyOf(lightValues, w.vertCount),
                Arrays.copyOf(layerIndices, w.vertCount),
                Arrays.copyOf(indices, w.idxCount),
                w.idxCount
        );
        MmsMeshData waterMesh = null;
        float minY = w.minY, maxY = w.maxY;
        if (ww.idxCount > 0) {
            waterMesh = new MmsMeshData(
                    Arrays.copyOf(wPositions, ww.vertCount * 3),
                    Arrays.copyOf(wTexCoords, ww.vertCount * 2),
                    Arrays.copyOf(wNormals, ww.vertCount * 3),
                    Arrays.copyOf(wSurfaceFlags, ww.vertCount),
                    Arrays.copyOf(wFallingFlags, ww.vertCount),
                    Arrays.copyOf(wSourceFlags, ww.vertCount),
                    Arrays.copyOf(wLight, ww.vertCount),
                    Arrays.copyOf(wLayers, ww.vertCount),
                    Arrays.copyOf(wIndices, ww.idxCount),
                    ww.idxCount
            );
            minY = Math.min(minY, ww.minY);
            maxY = Math.max(maxY, ww.maxY);
        }
        return new Result(mesh, waterMesh, minY, maxY);
    }

    /**
     * Smoothed per-corner normals from the height-field gradient. Corner
     * (cx, cz) sits between cells {cx-1, cx} × {cz-1, cz}; the central
     * difference over those four heights lies entirely within the sampler's
     * one-cell margin, so no neighbour-node reads are needed.
     */
    private static float[] computeCornerNormals(FastLodChunkData data, int cellsPerAxis, int cellSize) {
        int cornersPerAxis = cellsPerAxis + 1;
        float[] out = new float[cornersPerAxis * cornersPerAxis * 3];
        float invTwoCell = 1f / (2f * cellSize);
        for (int cx = 0; cx <= cellsPerAxis; cx++) {
            for (int cz = 0; cz <= cellsPerAxis; cz++) {
                float hPxNz = data.heightAt(cx, cz - 1);
                float hPxPz = data.heightAt(cx, cz);
                float hNxNz = data.heightAt(cx - 1, cz - 1);
                float hNxPz = data.heightAt(cx - 1, cz);
                float gx = (hPxNz + hPxPz - hNxNz - hNxPz) * invTwoCell;
                float gz = (hNxPz + hPxPz - hNxNz - hPxNz) * invTwoCell;
                float nx = -gx, ny = 1f, nz = -gz;
                float invLen = (float) (1.0 / Math.sqrt(nx * nx + 1.0 + nz * nz));
                int o = (cx * cornersPerAxis + cz) * 3;
                out[o]     = nx * invLen;
                out[o + 1] = ny * invLen;
                out[o + 2] = nz * invLen;
            }
        }
        return out;
    }

    /** Blocks the node-border foundation walls reach below the lower column of an edge. */
    static final int FOUNDATION_DEPTH = 32;
    /**
     * Y base of the node-local LOD encodings (LODQUAD16 y / WATERQUAD16 y count up from here): the world's
     * floor, so the 11-bit half-block (LOD) and 10-bit block (water) ranges cover [-384, 640) exactly.
     * The mesh origin carries it ({@code aOrigin.y}), so the shaders need no change. Until the engine's
     * node-mode LODQUAD16 (cv_lod) replaces this heightfield, this is the origin-shifted approach.
     */
    static final int LOD_Y_BASE = WorldConfiguration.MIN_Y;

    /** Bottom of a foundation wall under an edge whose lower column top is {@code lowerTop}. */
    static float foundationBottom(int lowerTop) {
        int bottom = Math.floorDiv(lowerTop - FOUNDATION_DEPTH, 16) * 16;
        return Math.max(WorldConfiguration.MIN_Y, bottom);
    }

    /**
     * Side geometry for one cell edge: the lit skirt toward a lower neighbour
     * (comparing REAL terrain heights — the seabed is regular terrain now),
     * plus — on node-border edges — a dark foundation wall descending below the lower column.
     *
     * <p>Foundation walls back any remaining border crack (neighbouring nodes
     * at other LOD levels sample at a different stride, so exact matches are
     * impossible) and seal underground sightlines through the node.
     */
    private void emitSideQuads(QuadWriter w, FastLodChunkData data,
                               int ix, int iz, int dx, int dz,
                               BlockType surface, int terrainH,
                               float wx, float wz, int cellSize, boolean nodeBorder) {
        int nH = data.heightAt(ix + dx, iz + dz);
        boolean hasSkirt = nH < terrainH;
        if (!hasSkirt && !nodeBorder) {
            return;
        }
        int faceIndex = faceForDirection(dx, dz).getIndex();
        int sideLayer = textureArray.getBlockFaceLayer(surface, faceIndex);
        if (hasSkirt) {
            // A real wall shows the column's strata: every drop at L0 (one column to the next,
            // as the native chunk it hands over to draws it) and a cut — ravine, sinkhole, cave
            // mouth — at any level. A drop between coarse cells is otherwise a slope, a
            // staircase of surface-topped steps, and keeps the surface's own side.
            int nx = ix + dx, nz = iz + dz;
            boolean interior = nx >= 0 && nz >= 0 && nx < data.level().cellsPerAxis()
                    && nz < data.level().cellsPerAxis();
            if (cellSize == 1 || (interior && isCutTop(data.surfaceAt(nx, nz), surface))) {
                forEachBand(surface, terrainH, nH, (top, bottom, block) ->
                        w.skirtQuad(wx, wz, cellSize, dx, dz, top, bottom,
                                textureArray.getBlockFaceLayer(block, faceIndex), 1f));
            } else {
                w.skirtQuad(wx, wz, cellSize, dx, dz, terrainH, nH, sideLayer, 1f);
            }
        }
        if (nodeBorder) {
            // Continue below the skirt bottom (or flush with the cell top when no skirt exists) down to
            // the lower of the two columns minus a margin - no fixed floor in a [-384, 640) world -
            // quantised to 16 blocks so neighbouring foundation walls still merge.
            float foundationTopY = hasSkirt ? nH : terrainH;
            float foundationBottom = foundationBottom(Math.min(terrainH, nH));
            if (foundationTopY > foundationBottom) {
                w.skirtQuad(wx, wz, cellSize, dx, dz, foundationTopY, foundationBottom, sideLayer,
                        FOUNDATION_LIGHT);
            }
        }
    }

    private static BlockType.Face faceForDirection(int dx, int dz) {
        if (dx > 0) return BlockType.Face.SIDE_EAST;
        if (dx < 0) return BlockType.Face.SIDE_WEST;
        if (dz > 0) return BlockType.Face.SIDE_SOUTH;
        return BlockType.Face.SIDE_NORTH;
    }

    /** One band of a wall: blocks {@code [bottom, top)} faced with {@code block}. */
    @FunctionalInterface
    interface BandSink {
        void band(float top, float bottom, BlockType block);
    }

    /**
     * The strata of a wall dropping from {@code top} to {@code bottom} below a cell whose top
     * is {@code surface}, as a real column is layered (both generators): the surface block,
     * the three blocks of what lies under it, then stone. Adjacent bands of one block are
     * emitted as one.
     */
    static void forEachBand(BlockType surface, int top, int bottom, BandSink sink) {
        BlockType under = underlying(surface);
        int[] cuts = {top, top - 1, top - 4, bottom};
        BlockType[] blocks = {surface, under, BlockType.STONE};
        int bandTop = top;
        for (int i = 0; i < 3; i++) {
            int bandBottom = Math.max(bottom, cuts[i + 1]);
            boolean last = i == 2 || bandBottom <= bottom;
            if (!last && blocks[i + 1] == blocks[i]) {
                continue; // same block below: one band
            }
            if (bandBottom < bandTop) {
                sink.band(bandTop, bandBottom, blocks[i]);
            }
            bandTop = bandBottom;
            if (bandTop <= bottom) {
                return;
            }
        }
    }

    /** What lies under a top block: the subsurface both generators lay below it. */
    static BlockType underlying(BlockType surface) {
        if (surface == BlockType.SAND || surface == BlockType.SANDSTONE) {
            return BlockType.SANDSTONE;
        }
        if (surface == BlockType.RED_SAND || surface == BlockType.RED_SANDSTONE) {
            return BlockType.RED_SANDSTONE;
        }
        if (surface == BlockType.GRASS || surface == BlockType.SNOWY_DIRT || surface == BlockType.SWAMPY_GRASS
                || surface == BlockType.DRY_GRASS
                || surface == BlockType.DIRT || surface == BlockType.GRAVEL || surface == BlockType.CLAY) {
            return BlockType.DIRT;
        }
        return surface == BlockType.ICE ? BlockType.ICE : BlockType.STONE;
    }

    /**
     * Whether a lower neighbour's top is the inside of a cut rather than ground: carving
     * exposes what lies under the surface ({@code exposedBlock}), so a cell topped with that
     * beside one that is not stands in a ravine, sinkhole or cave mouth.
     */
    private static boolean isCutTop(BlockType neighbour, BlockType own) {
        return neighbour != own && (neighbour == BlockType.STONE || neighbour == BlockType.MAGMA
                || neighbour == underlying(own));
    }

    /**
     * The block-aligned square a cave mouth occupies in its cell, {@code {inset, side}} in
     * blocks from the cell's corner, its area the carved share of the cell. Whole blocks
     * because pulled LOD quads sit on the block grid: a fractional notch was snapped piecewise
     * (positions to blocks, sizes to half blocks), so its floor, walls and the cell's top
     * missed each other. Never the whole cell: a rim always survives, so the cell reads as
     * ground with a hole in it rather than as a pit.
     *
     * @param coverage carved share of the cell footprint, 0..255
     */
    static int[] notchSquare(int cellSize, int coverage) {
        float frac = (float) Math.sqrt(coverage / 255f);
        frac = Math.max(MIN_NOTCH_FRACTION, Math.min(MAX_NOTCH_FRACTION, frac));
        int side = Math.max(1, Math.min(cellSize - 1, (int) (cellSize * frac))); // floor: never past the cap
        return new int[]{(cellSize - side) / 2, side};
    }

    /** The cell's top around its cave mouth: up to four flat rectangles. */
    private void emitRimTop(QuadWriter w, float wx, float wz, int cellSize, int y, int layer, int[] notch) {
        int a = notch[0], b = notch[0] + notch[1];
        rimRect(w, wx, wz, 0, 0, a, cellSize, y, layer);          // -x strip, full depth
        rimRect(w, wx, wz, b, 0, cellSize, cellSize, y, layer);   // +x strip, full depth
        rimRect(w, wx, wz, a, 0, b, a, y, layer);                 // -z between them
        rimRect(w, wx, wz, a, b, b, cellSize, y, layer);          // +z between them
    }

    private static void rimRect(QuadWriter w, float wx, float wz, int x0, int z0, int x1, int z1,
                                int y, int layer) {
        if (x1 <= x0 || z1 <= z0) {
            return;
        }
        w.axisAlignedQuad(wx + x0, y, wz + z0, wx + x1, y, wz + z0, wx + x1, y, wz + z1, wx + x0, y, wz + z1,
                          0, 1, 0, layer, 0f);
    }

    /**
     * A cave mouth, drawn as a pit through a hole in the cell's top ({@link #emitRimTop}): a
     * floor quad with four walls facing inward, layered like any cut ({@link #forEachBand}).
     *
     * <p>Additive geometry inside one cell, deliberately — the same shape of change as
     * {@link #emitTree}. The cell keeps its own surface height and its skirts, so seams,
     * neighbour cells and the water sheet are untouched; the node's Y bounds pick the notch
     * up on their own because the writer tracks them per quad.
     */
    /** The notch floor actually drawn: the mouth's floor, at most {@link #MAX_NOTCH_DEPTH} under the top. */
    static int notchFloorY(int terrainH, int floorY) {
        return terrainH - Math.min(terrainH - floorY, MAX_NOTCH_DEPTH);
    }

    private void emitCaveNotch(QuadWriter w, float wx, float wz, int[] notch,
                               int terrainH, int floorY, BlockType surface) {
        int y0 = notchFloorY(terrainH, floorY);
        float x0 = wx + notch[0], x1 = x0 + notch[1];
        float z0 = wz + notch[0], z1 = z0 + notch[1];

        int floorLayer = textureArray.getBlockFaceLayer(BlockType.STONE,
                BlockType.Face.TOP.getIndex());
        // Floor, seen from above.
        w.axisAlignedQuad(x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1,
                          0, 1, 0, floorLayer, 0f);
        // Walls face into the notch, so the far side is what you see looking down.
        int wallFace = BlockType.Face.SIDE_NORTH.getIndex();
        forEachBand(surface, terrainH, y0, (top, bottom, block) -> {
            int layer = textureArray.getBlockFaceLayer(block, wallFace);
            w.axisAlignedQuad(x1, top, z1, x1, top, z0, x1, bottom, z0, x1, bottom, z1,
                              -1, 0, 0, layer, 0f);
            w.axisAlignedQuad(x0, top, z0, x0, top, z1, x0, bottom, z1, x0, bottom, z0,
                              1, 0, 0, layer, 0f);
            w.axisAlignedQuad(x0, top, z1, x1, top, z1, x1, bottom, z1, x0, bottom, z1,
                              0, 0, -1, layer, 0f);
            w.axisAlignedQuad(x1, top, z0, x0, top, z0, x0, bottom, z0, x1, bottom, z0,
                              0, 0, 1, layer, 0f);
        });
    }

    /**
     * Tree silhouette: a {@code trunkWidth}-block trunk from the ground to the canopy, plus
     * the canopy box. At L0 ({@code trunkWidth} 1) the geometry is identical to the legacy
     * mesher. Coarse levels always keep the trunk — a canopy without one reads as a
     * floating clump of leaves — and widen it where a 1-block trunk would be under a pixel.
     * The trunk spans whole blocks from the tree's column ({@code [wx, wx+trunkWidth]}),
     * since LOD records store x/z in whole blocks; the 3-block canopy still covers it.
     */
    /**
     * @param fullCrown the stepped per-species crown (near rings: cells of 1-2 blocks); false = one box spanning the
     *                  crown (its widest tier, full height) - the tiers are under a few pixels there and cost VRAM
     */
    private void emitTree(QuadWriter w, float wx, float wz, int terrainH,
                          com.stonebreak.world.generation.features.VegetationGenerator.TreeKind kind, int trunkHeight,
                          int trunkWidth, boolean fullCrown) {
        float trunkBase = terrainH;
        float trunkTop  = terrainH + trunkHeight;
        float cx = wx + 0.5f;
        float cz = wz + 0.5f;
        float tx0 = wx, tx1 = wx + trunkWidth;
        float tz0 = wz, tz1 = wz + trunkWidth;

        int trunkLayer = textureArray.getBlockFaceLayer(kind.trunkBlock(),
                BlockType.Face.SIDE_NORTH.getIndex());
        w.axisAlignedQuad(tx1, trunkTop, tz0,
                          tx1, trunkTop, tz1,
                          tx1, trunkBase, tz1,
                          tx1, trunkBase, tz0,
                          1, 0, 0, trunkLayer, 0f);
        w.axisAlignedQuad(tx0, trunkTop, tz1,
                          tx0, trunkTop, tz0,
                          tx0, trunkBase, tz0,
                          tx0, trunkBase, tz1,
                          -1, 0, 0, trunkLayer, 0f);
        w.axisAlignedQuad(tx1, trunkTop, tz1,
                          tx0, trunkTop, tz1,
                          tx0, trunkBase, tz1,
                          tx1, trunkBase, tz1,
                          0, 0, 1, trunkLayer, 0f);
        w.axisAlignedQuad(tx0, trunkTop, tz0,
                          tx1, trunkTop, tz0,
                          tx1, trunkBase, tz0,
                          tx0, trunkBase, tz0,
                          0, 0, -1, trunkLayer, 0f);

        int leafTopLayer  = textureArray.getBlockFaceLayer(kind.leavesBlock(),
                BlockType.Face.TOP.getIndex());
        int leafSideLayer = textureArray.getBlockFaceLayer(kind.leavesBlock(),
                BlockType.Face.SIDE_NORTH.getIndex());
        // Per-species crowns (2026-11-20), sized like the native generator's trees (native/src/features.cpp) from the
        // sample's trunk height, as stacked boxes (voxel crowns are stepped too). The old stand-in was one 3x3x3 cube
        // on every species: far smaller than an elm or a pine, and floating above a cypress's pads. Box x/z stay on
        // the block grid (LODQUAD16 x/z are whole blocks); the lowest tier closes its underside (near rings are seen
        // from below).
        if (LEGACY_TREES) {   // dev A/B: the pre-2026-11-20 3x3x3 crown one block above the trunk top
            emitLeafBox(w, cx - 1.5f, trunkTop - 0.5f, cz - 1.5f, cx + 1.5f, trunkTop + 2.5f, cz + 1.5f,
                    leafTopLayer, leafSideLayer, false);
            return;
        }
        if (kind == com.stonebreak.world.generation.features.VegetationGenerator.TreeKind.DRY_OAK) {
            emitBareLimbs(w, wx, wz, trunkBase, trunkHeight, trunkWidth, trunkLayer, fullCrown);
        }
        int[] tiers = canopyTiers(kind, trunkHeight);
        if (!fullCrown) {
            int r = tiers[0];
            emitLeafBox(w, wx - r, trunkBase + tiers[1], wz - r, wx + trunkWidth + r,
                    trunkBase + tiers[tiers.length - 1], wz + trunkWidth + r, leafTopLayer, leafSideLayer, false);
            return;
        }
        for (int t = 0; t < tiers.length; t += 3) {
            int r = tiers[t];
            emitLeafBox(w, wx - r, trunkBase + tiers[t + 1], wz - r, wx + trunkWidth + r, trunkBase + tiers[t + 2],
                    wz + trunkWidth + r, leafTopLayer, leafSideLayer, t == 0);
        }
    }

    /**
     * A LOD tree's crown as tiers {radius, bottom, top} (blocks above the ground; radius r = a box 2r + trunk wide
     * around the trunk), widest first. From the native shapes: oak = a radius-2 crown from 2 below the trunk top plus
     * a radius-1 cap; elm = a radius-3 crown around the trunk top (its radius-4 disc is trimmed at 0.9 r) plus a
     * radius-2 top; pine = a stepped cone over the top ~70% of the tree (radius 2, 1, then the trunk-wide tip);
     * cypress = a radius-2 column of pads over the upper 65% of the trunk plus a radius-1 cap.
     */
    static int[] canopyTiers(com.stonebreak.world.generation.features.VegetationGenerator.TreeKind kind, int h) {
        return switch (kind) {
            case OAK -> new int[] {2, Math.max(1, h - 2), h + 1, 1, h + 1, h + 2};
            // The Shade's dry oak (DryOakTree): ragged leaf clumps, not a closed crown - a radius-1 clump round the
            // trunk top, among the log limbs emitBareLimbs draws.
            case DRY_OAK -> new int[] {1, h - 1, h + 2};
            case ELM -> new int[] {3, h - 1, h + 3, 2, h + 3, h + 5};
            case PINE -> {
                int total = h + 2;
                int start = Math.max(2, Math.round(h * 0.3f));
                int layers = Math.max(3, total - start);
                int wide = start + Math.max(1, Math.round(layers * 0.3f));
                int mid = Math.max(wide + 1, start + Math.round(layers * 0.85f));
                yield new int[] {2, start, wide, 1, wide, mid, 0, mid, Math.max(mid + 1, total + 1)};
            }
            case CYPRESS -> new int[] {2, h - Math.round(h * 0.65f), h - 1, 1, h - 1, h + 2};
        };
    }

    /**
     * The dry oak's gnarled crown: a log limb out of each side of the trunk top, 3-4 blocks long (per tree, from its
     * column) at staggered heights, each ending in an upturned tip - the gnarled sprawl of DryOakTree in boxes.
     * Coarse rings ({@code detailed} false) keep the silhouette, not the detail: each pair of opposite limbs is one
     * bar through the trunk top, no tips and no undersides - 10 quads a tree instead of 44 (a Shade wood is dense).
     */
    private static void emitBareLimbs(QuadWriter w, float wx, float wz, float trunkBase, int trunkHeight,
                                      int trunkWidth, int logLayer, boolean detailed) {
        int hash = (int) wx * 73856093 ^ (int) wz * 19349663;
        float tw = trunkWidth;
        float top = trunkBase + trunkHeight;
        float[] len = new float[4];
        for (int d = 0; d < 4; d++) {
            len[d] = 3 + ((hash >>> (d + 3)) & 1);
        }
        if (!detailed) {
            emitBox(w, wx - len[2], top - tw, wz, wx + tw + len[0], top, wz + tw, logLayer, logLayer, false, 0f);
            emitBox(w, wx, top - 1 - tw, wz - len[3], wx + tw, top - 1, wz + tw + len[1], logLayer, logLayer, false,
                    0f);
            return;
        }
        for (int d = 0; d < 4; d++) {
            float yTop = top - (d & 1);
            float yBot = yTop - tw;
            // the limb's near end at the trunk side, its far end len out; sx/sz = direction
            int sx = d == 0 ? 1 : d == 2 ? -1 : 0;
            int sz = d == 1 ? 1 : d == 3 ? -1 : 0;
            float x0 = sx > 0 ? wx + tw : sx < 0 ? wx - len[d] : wx;
            float x1 = sx > 0 ? wx + tw + len[d] : sx < 0 ? wx : wx + tw;
            float z0 = sz > 0 ? wz + tw : sz < 0 ? wz - len[d] : wz;
            float z1 = sz > 0 ? wz + tw + len[d] : sz < 0 ? wz : wz + tw;
            emitBox(w, x0, yBot, z0, x1, yTop, z1, logLayer, logLayer, true, 0f);
            float tx0 = sx > 0 ? x1 - tw : x0;
            float tz0 = sz > 0 ? z1 - tw : z0;
            emitBox(w, tx0, yTop, tz0, tx0 + tw, yTop + 2, tz0 + tw, logLayer, logLayer, false, 0f);
        }
    }

    /** A leaf box: top, four sides and (the lowest tier) the underside; alpha-tested leaf faces like the old crown. */
    private static void emitLeafBox(QuadWriter w, float xMin, float yBot, float zMin, float xMax, float yTop,
                                    float zMax, int topLayer, int sideLayer, boolean bottom) {
        emitBox(w, xMin, yBot, zMin, xMax, yTop, zMax, topLayer, sideLayer, bottom, 1f);
    }

    /** An axis-aligned box: top, four sides and optionally the underside; {@code cutout} 1 = alpha-tested faces. */
    private static void emitBox(QuadWriter w, float xMin, float yBot, float zMin, float xMax, float yTop,
                                float zMax, int topLayer, int sideLayer, boolean bottom, float cutout) {
        w.axisAlignedQuad(xMin, yTop, zMin, xMax, yTop, zMin,
                          xMax, yTop, zMax, xMin, yTop, zMax,
                          0, 1, 0, topLayer, cutout);
        w.axisAlignedQuad(xMax, yTop, zMin, xMax, yTop, zMax,
                          xMax, yBot, zMax, xMax, yBot, zMin,
                          1, 0, 0, sideLayer, cutout);
        w.axisAlignedQuad(xMin, yTop, zMax, xMin, yTop, zMin,
                          xMin, yBot, zMin, xMin, yBot, zMax,
                          -1, 0, 0, sideLayer, cutout);
        w.axisAlignedQuad(xMax, yTop, zMax, xMin, yTop, zMax,
                          xMin, yBot, zMax, xMax, yBot, zMax,
                          0, 0, 1, sideLayer, cutout);
        w.axisAlignedQuad(xMin, yTop, zMin, xMax, yTop, zMin,
                          xMax, yBot, zMin, xMin, yBot, zMin,
                          0, 0, -1, sideLayer, cutout);
        if (bottom) {
            w.axisAlignedQuad(xMin, yBot, zMax, xMax, yBot, zMax,
                              xMax, yBot, zMin, xMin, yBot, zMin,
                              0, -1, 0, topLayer, cutout);
        }
    }

    /**
     * Packs interleaved vertex/index writes into target arrays. The four
     * scalar slots map to aFlags.xyzw at upload; the terrain writer uses them
     * as (water, alphaTest, translucent, light) and the water-sheet writer as
     * (surfaceHeight, falling, source, light) per the water.vert contract.
     */
    /**
     * Pulled-quad twin of {@link QuadWriter}: the same three terrain emitters,
     * but rectangles are buffered per cell and greedy-merged before becoming
     * {@link MmsLodQuadCodec} records:
     * <ul>
     *   <li>cell tops with equal height + layer whose four corner normals are
     *       all exactly up merge into rectangles (lossless — the merged quad's
     *       normals are up too); sloped cells keep their smooth per-cell quad</li>
     *   <li>skirts / foundations with equal top, bottom, layer and light merge
     *       along their row</li>
     *   <li>tree quads are emitted as-is</li>
     * </ul>
     * Counts {@code idxCount} so the caller's emptiness check keeps working.
     */
    private static final class LodQuadWriter extends QuadWriter {
        private final MmsQuadMeshBuilder quads;
        private final float originX, originZ;
        private final int n, cellSize, baseX, baseZ;
        // Per-cell top buffer
        private final int[] topY, topLayer;
        private final boolean[] topPresent, topFlat;
        private final int[] topNormalPair01, topNormalPair23;
        // Per-direction skirt buffers: [dir][slot][cell]; slots 0..2 = a wall's strata bands,
        // top down (forEachBand), slot 3 = the node-border foundation
        private static final int SKIRT_SLOTS = 4;
        private static final int FOUNDATION_SLOT = SKIRT_SLOTS - 1;
        private final float[][][] skTop, skBot;
        private final int[][][] skLayer;
        private final boolean[][][] skPresent, skLit;

        LodQuadWriter(int estimatedQuads, float originX, float originZ,
                      int cellsPerAxis, int cellSize, int baseX, int baseZ) {
            super(null, null, null, null, null, null, null, null, null);
            this.quads = new MmsQuadMeshBuilder(estimatedQuads, MmsVertexFormat.LODQUAD16)
                .setOrigin(originX, LOD_Y_BASE, originZ);
            this.originX = originX;
            this.originZ = originZ;
            this.n = cellsPerAxis;
            this.cellSize = cellSize;
            this.baseX = baseX;
            this.baseZ = baseZ;
            int cells = n * n;
            topY = new int[cells];
            topLayer = new int[cells];
            topPresent = new boolean[cells];
            topFlat = new boolean[cells];
            topNormalPair01 = new int[cells];
            topNormalPair23 = new int[cells];
            skTop = new float[4][SKIRT_SLOTS][cells];
            skBot = new float[4][SKIRT_SLOTS][cells];
            skLayer = new int[4][SKIRT_SLOTS][cells];
            skPresent = new boolean[4][SKIRT_SLOTS][cells];
            skLit = new boolean[4][SKIRT_SLOTS][cells];
        }

        /** Flushes the buffered cells as merged records and packs the mesh. */
        MmsMeshData build() {
            flushTops();
            flushSkirts();
            return quads.build();
        }

        private void record(int face, float x, float yMin, float z, float w, float h,
                            int layer, boolean smooth, boolean lit, boolean alpha,
                            int nPair01, int nPair23) {
            int rx = Math.round(x - originX);
            int rz = Math.round(z - originZ);
            int yHalf = Math.round((yMin - LOD_Y_BASE) * 2f);
            int wHalf = Math.max(1, Math.round(w * 2f));
            int hHalf = Math.max(1, Math.round(h * 2f));
            if (yHalf < 0 || yHalf > 2047 || hHalf > 2047 || wHalf > 63) {
                // Outside the representable band. LODQUAD16 carries y (from LOD_Y_BASE) and h in
                // 11 bits of half blocks: exactly the world's [-384, 640).
                return;
            }
            if (!quads.addWords(
                    MmsLodQuadCodec.word0(rx, rz, yHalf, face),
                    MmsLodQuadCodec.word1(wHalf, hHalf, layer, alpha, smooth, lit),
                    nPair01, nPair23)) {
                return; // per-draw quad cap (never reached by a single LOD node)
            }
            idxCount += 6;
            vertCount += 4;
            if (yMin < minY) minY = yMin;
            float yMax = yMin + (face <= 1 ? 0f : h);
            if (yMax > maxY) maxY = yMax;
        }

        private static boolean sameNormal(float[] nrm, int a, int b) {
            return Math.abs(nrm[a] - nrm[b]) < 1e-5f && Math.abs(nrm[a + 1] - nrm[b + 1]) < 1e-5f
                && Math.abs(nrm[a + 2] - nrm[b + 2]) < 1e-5f;
        }

        @Override
        void topQuadSmooth(float wx, float y, float wz, int cellSize, int layer,
                           float[] cornerNormals, int ix, int iz, int cellsPerAxis) {
            int cpa = cellsPerAxis + 1;
            int n00 = (ix       * cpa + iz)     * 3;
            int n10 = ((ix + 1) * cpa + iz)     * 3;
            int n11 = ((ix + 1) * cpa + iz + 1) * 3;
            int n01 = (ix       * cpa + iz + 1) * 3;
            int cell = ix * n + iz;
            topPresent[cell] = true;
            topY[cell] = Math.round(y);
            topLayer[cell] = layer;
            // Mergeable when the four corner normals are identical (flat ground,
            // terraces, uniform slopes): a merged rectangle's bilinear normal is
            // then exactly that normal, so the merge is lossless.
            topFlat[cell] = sameNormal(cornerNormals, n00, n10) && sameNormal(cornerNormals, n00, n11)
                && sameNormal(cornerNormals, n00, n01);
            // Top-face corner order (FACE_VERTEX_OFFSETS): (0,·,1),(1,·,1),(1,·,0),(0,·,0)
            topNormalPair01[cell] = MmsLodQuadCodec.normalPair(
                cornerNormals[n01], cornerNormals[n01 + 1], cornerNormals[n01 + 2],
                cornerNormals[n11], cornerNormals[n11 + 1], cornerNormals[n11 + 2]);
            topNormalPair23[cell] = MmsLodQuadCodec.normalPair(
                cornerNormals[n10], cornerNormals[n10 + 1], cornerNormals[n10 + 2],
                cornerNormals[n00], cornerNormals[n00 + 1], cornerNormals[n00 + 2]);
            pendingTops++; // emission is deferred to build() (see flushTops)
        }

        private int pendingTops;

        /** True while buffered tops/skirts await {@link #build()}. */
        boolean hasPending() {
            if (pendingTops > 0) {
                return true;
            }
            for (boolean[][] kinds : skPresent) {
                for (boolean[] cells : kinds) {
                    for (boolean b : cells) {
                        if (b) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }

        private boolean sameTop(int a, int b) {
            return topPresent[b] && topFlat[b] && topY[a] == topY[b] && topLayer[a] == topLayer[b]
                && topNormalPair01[a] == topNormalPair01[b]; // identical uniform normal (pair23 == pair01)
        }

        private void flushTops() {
            if (pendingTops == 0) {
                return;
            }
            boolean[] done = new boolean[n * n];
            int maxUCells = maxUCells();
            for (int ix = 0; ix < n; ix++) {
                for (int iz = 0; iz < n; iz++) {
                    int cell = ix * n + iz;
                    if (!topPresent[cell] || done[cell]) {
                        continue;
                    }
                    float wx = baseX + ix * cellSize;
                    float wz = baseZ + iz * cellSize;
                    if (!topFlat[cell]) {
                        done[cell] = true;
                        record(0, wx, topY[cell], wz, cellSize, cellSize, topLayer[cell],
                            true, true, false, topNormalPair01[cell], topNormalPair23[cell]);
                        continue;
                    }
                    // Greedy rectangle: extend along z, then along x while every row matches.
                    // x is the record's u axis, whose extent is capped by the codec (see maxUCells).
                    int dz = 1;
                    while (iz + dz < n && !done[cell + dz] && sameTop(cell, cell + dz)) {
                        dz++;
                    }
                    int dx = 1;
                    outer:
                    while (ix + dx < n && dx < maxUCells) {
                        for (int k = 0; k < dz; k++) {
                            int c = (ix + dx) * n + iz + k;
                            if (done[c] || !sameTop(cell, c)) {
                                break outer;
                            }
                        }
                        dx++;
                    }
                    for (int a = 0; a < dx; a++) {
                        for (int k = 0; k < dz; k++) {
                            done[(ix + a) * n + iz + k] = true;
                        }
                    }
                    // Merged top with one uniform normal at every corner (exact).
                    record(0, wx, topY[cell], wz, dx * cellSize, dz * cellSize, topLayer[cell],
                        true, true, false, topNormalPair01[cell], topNormalPair23[cell]);
                }
            }
        }

        /**
         * Longest merged run along a record's u axis that the codec can hold:
         * {@code w} is 6 bits of half blocks (≤ 63 → 31 whole blocks). Longer
         * rectangles would be rejected by {@link #record} and vanish, leaving
         * the foundation walls below visible as bare "spires".
         */
        private int maxUCells() {
            return Math.max(1, 63 / (2 * cellSize));
        }

        private static int dirIndex(int dx, int dz) {
            return dx > 0 ? 0 : dx < 0 ? 1 : dz > 0 ? 2 : 3;
        }

        @Override
        void skirtQuad(float wx, float wz, int cellSize,
                       int dx, int dz, float fTop, float fBot, int layer, float lightVal) {
            int ix = Math.round((wx - baseX) / cellSize);
            int iz = Math.round((wz - baseZ) / cellSize);
            int cell = ix * n + iz;
            int dir = dirIndex(dx, dz);
            // Foundations are emitted with FOUNDATION_LIGHT (0) and reach below both columns; skirt bands are
            // lit and arrive top down, each taking the next slot so bands merge along a row
            // with the same band of their neighbours.
            int kind = FOUNDATION_SLOT;
            if (lightVal > 0.5f) {
                kind = 0;
                while (kind < FOUNDATION_SLOT - 1 && skPresent[dir][kind][cell]) {
                    kind++;
                }
            }
            skPresent[dir][kind][cell] = true;
            skTop[dir][kind][cell] = fTop;
            skBot[dir][kind][cell] = fBot;
            skLayer[dir][kind][cell] = layer;
            skLit[dir][kind][cell] = lightVal > 0.5f;
        }

        private boolean sameSkirt(int dir, int kind, int a, int b) {
            return skPresent[dir][kind][b] && skTop[dir][kind][a] == skTop[dir][kind][b]
                && skBot[dir][kind][a] == skBot[dir][kind][b]
                && skLayer[dir][kind][a] == skLayer[dir][kind][b]
                && skLit[dir][kind][a] == skLit[dir][kind][b];
        }

        private void flushSkirts() {
            int maxUCells = maxUCells();
            for (int dir = 0; dir < 4; dir++) {
                boolean alongZ = dir < 2; // ±x faces run along z; ±z faces run along x
                int face = dir == 0 ? 4 : dir == 1 ? 5 : dir == 2 ? 3 : 2;
                for (int kind = 0; kind < SKIRT_SLOTS; kind++) {
                    boolean[] done = new boolean[n * n];
                    for (int line = 0; line < n; line++) {
                        for (int pos = 0; pos < n; pos++) {
                            int ix = alongZ ? line : pos;
                            int iz = alongZ ? pos : line;
                            int cell = ix * n + iz;
                            if (!skPresent[dir][kind][cell] || done[cell]) {
                                continue;
                            }
                            int run = 1;
                            while (pos + run < n && run < maxUCells) {
                                int c = alongZ ? ix * n + iz + run : (ix + run) * n + iz;
                                if (done[c] || !sameSkirt(dir, kind, cell, c)) {
                                    break;
                                }
                                run++;
                            }
                            for (int r = 0; r < run; r++) {
                                done[alongZ ? ix * n + iz + r : (ix + r) * n + iz] = true;
                            }
                            float wx = baseX + ix * cellSize;
                            float wz = baseZ + iz * cellSize;
                            float x = dir == 0 ? wx + cellSize : wx;
                            float z = dir == 2 ? wz + cellSize : wz;
                            record(face, x, skBot[dir][kind][cell], z, run * cellSize,
                                skTop[dir][kind][cell] - skBot[dir][kind][cell],
                                skLayer[dir][kind][cell], false, skLit[dir][kind][cell], false, 0, 0);
                        }
                    }
                }
            }
        }

        @Override
        void axisAlignedQuad(float x0, float y0, float z0,
                             float x1, float y1, float z1,
                             float x2, float y2, float z2,
                             float x3, float y3, float z3,
                             float nx, float ny, float nz, int layer, float alphaFlag) {
            float minX = Math.min(Math.min(x0, x1), Math.min(x2, x3));
            float maxX = Math.max(Math.max(x0, x1), Math.max(x2, x3));
            float lo = Math.min(Math.min(y0, y1), Math.min(y2, y3));
            float hi = Math.max(Math.max(y0, y1), Math.max(y2, y3));
            float minZ = Math.min(Math.min(z0, z1), Math.min(z2, z3));
            float maxZ = Math.max(Math.max(z0, z1), Math.max(z2, z3));
            int face = ny > 0.5f ? 0 : ny < -0.5f ? 1 : nz < -0.5f ? 2 : nz > 0.5f ? 3 : nx > 0.5f ? 4 : 5;
            // u axis: x for ±Y/±Z faces, z for ±X; v axis: z for ±Y, else y.
            float w = face >= 4 ? maxZ - minZ : maxX - minX;
            float h = face <= 1 ? maxZ - minZ : hi - lo;
            record(face, minX, lo, minZ, w, h, layer, false, true, alphaFlag > 0.5f, 0, 0);
        }
    }

    /**
     * Pulled twin of the water {@link QuadWriter}: sea-sheet cells are buffered
     * and greedy-merged into rectangles (they all share y and flags) — an open
     * ocean node becomes one WATERQUAD16 record instead of one per cell.
     */
    private static final class LodWaterWriter extends QuadWriter {
        private final MmsQuadMeshBuilder quads;
        private final float originX, originZ;
        private final int n, cellSize, baseX, baseZ;
        private final boolean[] present;
        /** Water-column depth per cell, in blocks — merged cells must agree on it. */
        private final int[] depth;
        private float sheetY;
        private float sheetFlag;
        private int pending;

        LodWaterWriter(int estimatedQuads, float originX, float originZ,
                       int cellsPerAxis, int cellSize, int baseX, int baseZ) {
            super(null, null, null, null, null, null, null, null, null);
            this.quads = new MmsQuadMeshBuilder(estimatedQuads, MmsVertexFormat.WATERQUAD16)
                .setOrigin(originX, LOD_Y_BASE, originZ);
            this.originX = originX;
            this.originZ = originZ;
            this.n = cellsPerAxis;
            this.cellSize = cellSize;
            this.baseX = baseX;
            this.baseZ = baseZ;
            this.present = new boolean[n * n];
            this.depth = new int[n * n];
        }

        boolean hasPending() {
            return pending > 0 || notchSheets > 0;
        }

        /** Water sheets emitted straight away (flooded cave mouths: one record each, never merged). */
        private int notchSheets;

        @Override
        void notchSheet(float wx, float y, float wz, int size, int layer, float xFlag) {
            if (emit(wx, wz, size, size, Math.max(layer, 0), y, xFlag)) {
                notchSheets++;
            }
        }

        MmsMeshData build() {
            boolean[] done = new boolean[n * n];
            for (int ix = 0; ix < n; ix++) {
                for (int iz = 0; iz < n; iz++) {
                    int cell = ix * n + iz;
                    if (!present[cell] || done[cell]) {
                        continue;
                    }
                    int maxCells = Math.max(1, 16 / cellSize); // record extents are capped at 16 blocks
                    // Depth is one value per record, so only cells that stand
                    // equally deep may merge — otherwise a shoreline's shallows
                    // would be swallowed by the deep cell they merged with.
                    int cellDepth = depth[cell];
                    int dz = 1;
                    while (iz + dz < n && dz < maxCells && present[cell + dz] && !done[cell + dz]
                            && depth[cell + dz] == cellDepth) {
                        dz++;
                    }
                    int dx = 1;
                    outer:
                    while (ix + dx < n && dx < maxCells) {
                        for (int k = 0; k < dz; k++) {
                            int c = (ix + dx) * n + iz + k;
                            if (!present[c] || done[c] || depth[c] != cellDepth) {
                                break outer;
                            }
                        }
                        dx++;
                    }
                    for (int a = 0; a < dx; a++) {
                        for (int k = 0; k < dz; k++) {
                            done[(ix + a) * n + iz + k] = true;
                        }
                    }
                    emit(baseX + ix * cellSize, baseZ + iz * cellSize, dx * cellSize, dz * cellSize,
                            cellDepth, sheetY, sheetFlag);
                }
            }
            return quads.build();
        }

        private boolean emit(float wx, float wz, int w, int h, int cellDepth, float y, float flag) {
            int cellY = (int) Math.floor(y) + 1; // sheet sits 0.125 below the cell's top: cell = SEA_LEVEL
            int qx = Math.round(wx - originX);
            int qz = Math.round(wz - originZ);
            // WATERQUAD16 carries y in 10 bits of whole blocks, covering WORLD_HEIGHT 1024;
            // a lake or river perched high in the column must not be silently dropped.
            int localCellY = cellY - LOD_Y_BASE; // node-local from the world floor (mesh origin Y)
            float localY = y - LOD_Y_BASE;
            if (qx < 0 || qx > 255 || qz < 0 || qz > 255 || localCellY < 0 || localCellY > 1023) {
                return false;
            }
            if (!quads.addWords(
                    MmsWaterQuadCodec.word0(qx, localCellY, qz, 0, false, false, true),
                    MmsWaterQuadCodec.word1(localCellY, localY, localY, localY, localY),
                    MmsWaterQuadCodec.word2(flag, flag, flag, flag),
                    MmsWaterQuadCodec.word3(w, h, MmsWaterQuadCodec.NO_FLOW, cellDepth))) {
                return false;
            }
            idxCount += 6;
            vertCount += 4;
            if (y < minY) minY = y;
            if (y > maxY) maxY = y;
            return true;
        }

        @Override
        void topQuadFlat(float wx, float y, float wz, int cellSize, int layer, float xFlag) {
            int ix = Math.round((wx - baseX) / cellSize);
            int iz = Math.round((wz - baseZ) / cellSize);
            present[ix * n + iz] = true;
            depth[ix * n + iz] = Math.max(layer, 0);  // the water-column depth; see the caller
            sheetY = y;
            sheetFlag = xFlag;
            pending++;
        }
    }

    private static class QuadWriter {
        final float[] pos, tex, nrm, flagX, flagY, flagZ, flagW, layers;
        final int[] idx;
        int vertCount = 0;
        int idxCount  = 0;
        float minY = Float.POSITIVE_INFINITY;
        float maxY = Float.NEGATIVE_INFINITY;
        /** Block-aligned anchor that tiled UVs are measured from (the node's base). */
        int uvBaseX, uvBaseZ;

        QuadWriter(float[] pos, float[] tex, float[] nrm,
                   float[] flagX, float[] flagY, float[] flagZ, float[] flagW,
                   float[] layers, int[] idx) {
            this.pos = pos;
            this.tex = tex;
            this.nrm = nrm;
            this.flagX = flagX;
            this.flagY = flagY;
            this.flagZ = flagZ;
            this.flagW = flagW;
            this.layers = layers;
            this.idx = idx;
        }

        /**
         * Flat-up top quad. Terrain never uses this anymore; the water writer
         * emits sheets with it ({@code xFlag} = surface-height fraction, and
         * flags.w = 0: still water, since water.vert reads that slot as the
         * river flow code).
         */
        /**
         * A water sheet over a flooded cave mouth: a {@code size}-block square at {@code (wx, wz)} (block aligned,
         * inside one cell). Flags as {@link #topQuadFlat}.
         */
        void notchSheet(float wx, float y, float wz, int size, int layer, float xFlag) {
            topQuadFlat(wx, y, wz, size, layer, xFlag);
        }

        void topQuadFlat(float wx, float y, float wz, int cellSize, int layer, float xFlag) {
            float x1 = wx + cellSize;
            float z1 = wz + cellSize;
            int v0 = pushVert(wx, y, wz, 0f, 0f, 0, 1, 0, xFlag, 0f, 0f, layer);
                    pushVert(x1, y, wz, 1f, 0f, 0, 1, 0, xFlag, 0f, 0f, layer);
                    pushVert(x1, y, z1, 1f, 1f, 0, 1, 0, xFlag, 0f, 0f, layer);
                    pushVert(wx, y, z1, 0f, 1f, 0, 1, 0, xFlag, 0f, 0f, layer);
            pushQuadIndices(v0);
        }

        /**
         * Terrain top quad with per-vertex gradient normals looked up from the
         * shared corner grid. Vertex order: (wx,wz) → (x1,wz) → (x1,z1) →
         * (wx,z1), i.e. corners (ix,iz), (ix+1,iz), (ix+1,iz+1), (ix,iz+1).
         */
        void topQuadSmooth(float wx, float y, float wz, int cellSize, int layer,
                           float[] cornerNormals, int ix, int iz, int cellsPerAxis) {
            float x1 = wx + cellSize;
            float z1 = wz + cellSize;
            int cpa = cellsPerAxis + 1;
            int n00 = (ix       * cpa + iz)     * 3;
            int n10 = ((ix + 1) * cpa + iz)     * 3;
            int n11 = ((ix + 1) * cpa + iz + 1) * 3;
            int n01 = (ix       * cpa + iz + 1) * 3;
            int v0 = pushTiled(0, wx, y, wz,
                    cornerNormals[n00], cornerNormals[n00 + 1], cornerNormals[n00 + 2], 0f, 0f, 1f, layer);
                    pushTiled(0, x1, y, wz,
                    cornerNormals[n10], cornerNormals[n10 + 1], cornerNormals[n10 + 2], 0f, 0f, 1f, layer);
                    pushTiled(0, x1, y, z1,
                    cornerNormals[n11], cornerNormals[n11 + 1], cornerNormals[n11 + 2], 0f, 0f, 1f, layer);
                    pushTiled(0, wx, y, z1,
                    cornerNormals[n01], cornerNormals[n01 + 1], cornerNormals[n01 + 2], 0f, 0f, 1f, layer);
            pushQuadIndices(v0);
        }

        /** Skirt face on one cell edge descending from fTop to fBot. */
        void skirtQuad(float wx, float wz, int cellSize,
                       int dx, int dz, float fTop, float fBot, int layer, float lightVal) {
            float x1 = wx + cellSize;
            float z1 = wz + cellSize;
            if (dx > 0) {
                int v0 = pushTiled(4, x1, fTop, wz, 1, 0, 0, 0f, 0f, lightVal, layer);
                        pushTiled(4, x1, fTop, z1, 1, 0, 0, 0f, 0f, lightVal, layer);
                        pushTiled(4, x1, fBot, z1, 1, 0, 0, 0f, 0f, lightVal, layer);
                        pushTiled(4, x1, fBot, wz, 1, 0, 0, 0f, 0f, lightVal, layer);
                pushQuadIndices(v0);
            } else if (dx < 0) {
                int v0 = pushTiled(5, wx, fTop, z1, -1, 0, 0, 0f, 0f, lightVal, layer);
                        pushTiled(5, wx, fTop, wz, -1, 0, 0, 0f, 0f, lightVal, layer);
                        pushTiled(5, wx, fBot, wz, -1, 0, 0, 0f, 0f, lightVal, layer);
                        pushTiled(5, wx, fBot, z1, -1, 0, 0, 0f, 0f, lightVal, layer);
                pushQuadIndices(v0);
            } else if (dz > 0) {
                int v0 = pushTiled(3, x1, fTop, z1, 0, 0, 1, 0f, 0f, lightVal, layer);
                        pushTiled(3, wx, fTop, z1, 0, 0, 1, 0f, 0f, lightVal, layer);
                        pushTiled(3, wx, fBot, z1, 0, 0, 1, 0f, 0f, lightVal, layer);
                        pushTiled(3, x1, fBot, z1, 0, 0, 1, 0f, 0f, lightVal, layer);
                pushQuadIndices(v0);
            } else {
                int v0 = pushTiled(2, wx, fTop, wz, 0, 0, -1, 0f, 0f, lightVal, layer);
                        pushTiled(2, x1, fTop, wz, 0, 0, -1, 0f, 0f, lightVal, layer);
                        pushTiled(2, x1, fBot, wz, 0, 0, -1, 0f, 0f, lightVal, layer);
                        pushTiled(2, wx, fBot, wz, 0, 0, -1, 0f, 0f, lightVal, layer);
                pushQuadIndices(v0);
            }
        }

        void axisAlignedQuad(float x0, float y0, float z0,
                             float x1, float y1, float z1,
                             float x2, float y2, float z2,
                             float x3, float y3, float z3,
                             float nx, float ny, float nz, int layer, float alphaFlag) {
            int face = ny > 0.5f ? 0 : ny < -0.5f ? 1 : nz < -0.5f ? 2 : nz > 0.5f ? 3 : nx > 0.5f ? 4 : 5;
            int v0 = pushTiled(face, x0, y0, z0, nx, ny, nz, 0f, alphaFlag, 1f, layer);
                    pushTiled(face, x1, y1, z1, nx, ny, nz, 0f, alphaFlag, 1f, layer);
                    pushTiled(face, x2, y2, z2, nx, ny, nz, 0f, alphaFlag, 1f, layer);
                    pushTiled(face, x3, y3, z3, nx, ny, nz, 0f, alphaFlag, 1f, layer);
            pushQuadIndices(v0);
        }

        /**
         * {@link #pushVert} with a block-tiled UV (one repetition per block on
         * the block grid, native face orientation) — the per-vertex twin of
         * {@link MmsLodQuadCodec#tiledTexCoord}. Positions are taken relative
         * to the node's block-aligned base so the UVs stay small and exact in
         * COMPACT20's half floats.
         */
        private int pushTiled(int face, float x, float y, float z,
                              float nx, float ny, float nz,
                              float fx, float fy, float fw, int layer) {
            float lx = x - uvBaseX, lz = z - uvBaseZ;
            return pushVert(x, y, z,
                    MmsLodQuadCodec.tiledTexCoord(face, lx, y, lz, 0),
                    MmsLodQuadCodec.tiledTexCoord(face, lx, y, lz, 1),
                    nx, ny, nz, fx, fy, fw, layer);
        }

        private int pushVert(float x, float y, float z,
                             float u, float v,
                             float nx, float ny, float nz,
                             float fx, float fy, float fw, int layer) {
            int vi = vertCount;
            int p3 = vi * 3, p2 = vi * 2;
            pos[p3] = x; pos[p3 + 1] = y; pos[p3 + 2] = z;
            tex[p2] = u; tex[p2 + 1] = v;
            nrm[p3] = nx; nrm[p3 + 1] = ny; nrm[p3 + 2] = nz;
            flagX[vi] = fx;
            flagY[vi] = fy;
            flagZ[vi] = 0f;
            flagW[vi] = fw;
            layers[vi] = layer;
            if (y < minY) minY = y;
            if (y > maxY) maxY = y;
            vertCount = vi + 1;
            return vi;
        }

        private void pushQuadIndices(int v0) {
            idx[idxCount++] = v0;
            idx[idxCount++] = v0 + 1;
            idx[idxCount++] = v0 + 2;
            idx[idxCount++] = v0;
            idx[idxCount++] = v0 + 2;
            idx[idxCount++] = v0 + 3;
        }
    }
}
