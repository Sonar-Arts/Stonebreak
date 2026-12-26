package com.stonebreak.rendering.sbo;

import com.openmason.engine.format.mesh.ParsedMeshData;
import com.stonebreak.format.sbo.SBOParseResult;
import com.openmason.engine.voxel.RenderLayer;
import com.openmason.engine.voxel.stamp.StampMeshProcessor.BlockStamp;
import com.openmason.engine.voxel.stamp.StampPlanarGeometry;
import com.openmason.engine.voxel.stamp.render.StampCache;
import com.stonebreak.blocks.BlockType;
import com.openmason.engine.rendering.blockdisplay.DisplayMesh;
import com.openmason.engine.rendering.blockdisplay.BlockDisplayMeshes;
import com.stonebreak.rendering.textures.BlockTextureArray;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Builds per-block hand-rendering meshes from SBO geometry so in-hand renders
 * match the in-world SBO model shape.
 *
 * <p>Without this registry, {@code HandItemRenderer} falls back to a generic
 * cross or cube, which means a custom rose SBO's two-plane geometry is
 * visible in-world (via {@code StampRendererAPI}) but held-in-hand always
 * renders as a symmetric cross. This class closes that gap by converting each
 * SBO's {@link ParsedMeshData} into a {@link BlockDisplayMeshes} layered mesh
 * sized to the hand viewport, sampling the block texture array with the
 * model's tile-local UVs.
 *
 * <p>Scope: cross-plane flowers (single texture layer, shared vertices) and
 * shaped non-cube blocks — the oak door, stairs, stalagmites (per-face texture layers derived
 * from {@code triangleToFaceId}, de-indexed so each triangle can carry its own
 * layer). Cube blocks already render as cubes in-hand with per-face layers —
 * no mismatch to fix there.
 */
public class SBOHandMeshRegistry {

    private static final Logger logger = LoggerFactory.getLogger(SBOHandMeshRegistry.class);

    private final BlockDisplayMeshes displayMeshes;
    private final BlockTextureArray textureArray;
    private final Map<BlockType, DisplayMesh> meshesByBlock = new HashMap<>();
    /** Blocks drawn with alpha test: flowers, pane / X models and CUTOUT-layer shaped models. */
    private final Set<BlockType> cutoutMeshBlocks = new HashSet<>();

    public SBOHandMeshRegistry(BlockDisplayMeshes displayMeshes, BlockTextureArray textureArray) {
        this.displayMeshes = displayMeshes;
        this.textureArray = textureArray;
    }

    /**
     * Build hand-rendering meshes for all SBO blocks whose in-world shape is
     * not a plain cube: flowers (cross planes), animated blocks (doors, the
     * campfire) and every shaped block (stairs, stalagmites, chests, racks…).
     *
     * @param bridge     the populated SBO bridge
     * @param stampCache the baked world stamps, or null; a block whose default
     *                   stamp leaves any boundary plane open is shaped, the same
     *                   rule the chunk mesher uses to keep it off the cube path
     * @return number of meshes built
     */
    public int buildMeshes(SBOBlockBridge bridge, StampCache stampCache) {
        meshesByBlock.clear();
        cutoutMeshBlocks.clear();
        if (displayMeshes == null) {
            logger.warn("BlockDisplayMeshes unavailable — SBO hand meshes will not be built");
            return 0;
        }
        int built = 0;

        for (BlockType type : BlockType.values()) {
            boolean animated = com.stonebreak.blocks.anim.AnimatedBlockRegistry.isAnimatedType(type);
            // Multi-face models: doors, stairs, slabs, walls, stalagmites and cacti need per-triangle
            // layers. A stalagmite item is always a size-1 stalagmite, which is the SBO's
            // default model — so drops, icons and the held item show that shape.
            boolean multiFace = animated || type.collidesByModel()
                    || type == BlockType.LIMESTONE_STALAGMITE || type == BlockType.CACTUS
                    || isShaped(stampCache, type);
            if (!bridge.isSBOBlock(type)) continue;

            SBOParseResult sbo = bridge.getSBODefinition(type);
            ParsedMeshData mesh = sbo.meshData();
            // Pane and X models (saplings) display like flowers: the flat model, not a cube.
            boolean cutout = type.isFlower() || StampPlanarGeometry.isPlanar(mesh);
            if (!cutout && !multiFace) continue;
            if (mesh == null || !mesh.hasGeometry() || mesh.indices() == null) {
                logger.debug("No SBO geometry for {} — falling back to the cross/cube display mesh", type);
                continue;
            }

            String name = "sbo_hand_" + type.name().toLowerCase();
            DisplayMesh resource;
            if (multiFace) {
                // Multi-face model (door, stairs): per-triangle texture layers.
                resource = displayMeshes.createLayeredMesh(name,
                        buildInterleavedPerFace(type, mesh), sequentialIndices(mesh.indices().length));
                if (type.getRenderLayer() == RenderLayer.CUTOUT) {
                    cutoutMeshBlocks.add(type); // see-through texels (a rack's gaps) need alpha test
                }
            } else {
                // Flowers and pane / X models: one layer everywhere (unchanged path).
                int layer = textureArray.getBlockFaceLayer(type, 0);
                resource = displayMeshes.createLayeredMesh(name,
                        buildInterleaved(mesh, layer), mesh.indices());
                cutoutMeshBlocks.add(type);
            }
            meshesByBlock.put(type, resource);
            built++;
            logger.info("Built SBO hand mesh for {} — {} verts, {} tris",
                    type, mesh.getVertexCount(), mesh.getTriangleCount());
        }

        logger.info("SBO hand mesh registry: built {} meshes", built);
        return built;
    }

    /**
     * True when a held, dropped or slotted block has something to draw: legacy
     * atlas coordinates, or an SBO model (SBO-only blocks such as the campfire
     * declare {@code atlasX/Y = -1} and texture from the block texture array).
     */
    public static boolean isDisplayable(BlockType type) {
        // One rule for hand, drops and every UI slot: Item.hasIcon.
        return type != null && type != BlockType.AIR && type.hasIcon();
    }

    /**
     * True when the block's default world stamp leaves part of some boundary
     * plane open — it is not a cube, so a cube in hand would misrepresent it.
     * Cube-like blocks with detail (ore nuggets) fill every plane and stay cubes.
     */
    private static boolean isShaped(StampCache stampCache, BlockType type) {
        BlockStamp stamp = stampCache != null ? stampCache.get(type) : null;
        if (stamp == null || stamp.occludesFace() == null) {
            return false;
        }
        for (boolean occludes : stamp.occludesFace()) {
            if (!occludes) {
                return true;
            }
        }
        return false;
    }

    /**
     * Get the SBO-derived hand mesh for a block, or null if none exists.
     * Callers should fall back to their default rendering path on null.
     */
    public DisplayMesh getMesh(BlockType type) {
        if (type == null) return null;
        return meshesByBlock.get(type);
    }

    /**
     * True when the block's display mesh has transparent cut-outs (a flower,
     * a pane / X model, a CUTOUT-layer shaped model), so it must be drawn
     * with alpha test.
     */
    public boolean isCutoutMesh(BlockType type) {
        return type != null && cutoutMeshBlocks.contains(type);
    }

    /**
     * Interleave {@code x,y,z,u,v,layer} for {@link BlockDisplayMeshes#createLayeredMesh},
     * normalizing the mesh to fit the held-item viewport (-0.5..0.5 cube). UVs
     * are the SBO model's tile-local coordinates; {@code layer} selects the
     * block texture array layer.
     */
    private float[] buildInterleaved(ParsedMeshData mesh, int layer) {
        float[] verts = mesh.vertices();
        float[] uvs = mesh.texCoords();
        int vCount = mesh.getVertexCount();

        // Bounding box — we normalize to -0.5..0.5 so arbitrarily-sized SBO
        // authoring (16-unit Minecraft-style, 1-unit local, etc.) fits the
        // hand viewport without requiring matching convention at edit time.
        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < vCount; i++) {
            float x = verts[i * 3];
            float y = verts[i * 3 + 1];
            float z = verts[i * 3 + 2];
            if (x < minX) minX = x;
            if (x > maxX) maxX = x;
            if (y < minY) minY = y;
            if (y > maxY) maxY = y;
            if (z < minZ) minZ = z;
            if (z > maxZ) maxZ = z;
        }
        float sizeX = maxX - minX;
        float sizeY = maxY - minY;
        float sizeZ = maxZ - minZ;
        float maxSize = Math.max(sizeX, Math.max(sizeY, sizeZ));
        if (maxSize <= 0.0001f) maxSize = 1.0f;
        float scale = 1.0f / maxSize; // uniform scale — preserves aspect
        float cx = (minX + maxX) * 0.5f;
        float cy = (minY + maxY) * 0.5f;
        float cz = (minZ + maxZ) * 0.5f;

        float[] out = new float[vCount * 6];
        for (int i = 0; i < vCount; i++) {
            int s = i * 3;
            int t = i * 2;
            int d = i * 6;
            out[d]     = (verts[s]     - cx) * scale;
            out[d + 1] = (verts[s + 1] - cy) * scale;
            out[d + 2] = (verts[s + 2] - cz) * scale;
            out[d + 3] = (uvs != null && t     < uvs.length) ? uvs[t]     : 0f;
            out[d + 4] = (uvs != null && t + 1 < uvs.length) ? uvs[t + 1] : 0f;
            out[d + 5] = layer;
        }
        return out;
    }

    /**
     * De-indexed variant of {@link #buildInterleaved} for multi-face models
     * (the door): each triangle's vertices carry the texture-array layer of
     * that triangle's face ({@code triangleToFaceId} → GMR→MMS →
     * {@code getBlockFaceLayer}). Vertices shared between faces are duplicated
     * because the layer is a per-vertex attribute. Geometry is normalized to
     * the same -0.5..0.5 viewport cube, preserving aspect (a 1×2×0.1 door
     * shows as a tall thin panel).
     */
    private float[] buildInterleavedPerFace(BlockType type, ParsedMeshData mesh) {
        float[] verts = mesh.vertices();
        int[] indices = mesh.indices();
        int vCount = mesh.getVertexCount();

        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < vCount; i++) {
            float x = verts[i * 3];
            float y = verts[i * 3 + 1];
            float z = verts[i * 3 + 2];
            if (x < minX) minX = x;
            if (x > maxX) maxX = x;
            if (y < minY) minY = y;
            if (y > maxY) maxY = y;
            if (z < minZ) minZ = z;
            if (z > maxZ) maxZ = z;
        }
        float maxSize = Math.max(maxX - minX, Math.max(maxY - minY, maxZ - minZ));
        if (maxSize <= 0.0001f) maxSize = 1.0f;
        float scale = 1.0f / maxSize;
        float cx = (minX + maxX) * 0.5f;
        float cy = (minY + maxY) * 0.5f;
        float cz = (minZ + maxZ) * 0.5f;

        // Face-per-triangle comes from the same geometric classification the
        // chunk mesher uses, so a model with more than six faces (a stair has
        // ten) picks the right layer per triangle instead of clamping the
        // authored GMR id into the bottom face.
        com.openmason.engine.voxel.stamp.StampNormalComputer.ProcessedMesh processed =
                com.openmason.engine.voxel.stamp.StampNormalComputer.compute(
                        verts, mesh.texCoords(), indices);
        float[] deVerts = processed.vertices();
        float[] deUvs = processed.texCoords();
        int[] triFaces = processed.triangleFaces();
        boolean[] triFlush = processed.triangleFlush();
        // Interior detail triangles ride their own authored material's layer, the
        // same rule the chunk mesher applies (StampMeshProcessor), so the held item
        // and the placed block texture identically.
        int[] authoredFaces = mesh.triangleToFaceId();
        boolean hasAuthoredFaces = authoredFaces != null && authoredFaces.length >= triFaces.length;

        float[] out = new float[indices.length * 6];
        for (int tri = 0; tri < triFaces.length; tri++) {
            float layer = (!triFlush[tri] && hasAuthoredFaces)
                    ? textureArray.getBlockFaceLayerForAuthoredFace(type, null, authoredFaces[tri], triFaces[tri])
                    : textureArray.getBlockFaceLayer(type, triFaces[tri]);
            for (int corner = 0; corner < 3; corner++) {
                int vi = tri * 3 + corner;
                int s = vi * 3;
                int t = vi * 2;
                int d = vi * 6;
                out[d]     = (deVerts[s]     - cx) * scale;
                out[d + 1] = (deVerts[s + 1] - cy) * scale;
                out[d + 2] = (deVerts[s + 2] - cz) * scale;
                out[d + 3] = deUvs[t];
                out[d + 4] = deUvs[t + 1];
                out[d + 5] = layer;
            }
        }
        return out;
    }

    /** 0..n-1 index buffer for de-indexed geometry. */
    private static int[] sequentialIndices(int count) {
        int[] indices = new int[count];
        for (int i = 0; i < count; i++) {
            indices[i] = i;
        }
        return indices;
    }

    /**
     * Release GPU resources held by all registered meshes.
     */
    public void cleanup() {
        for (DisplayMesh resource : meshesByBlock.values()) {
            if (resource != null) {
                resource.close();
            }
        }
        meshesByBlock.clear();
    }
}
