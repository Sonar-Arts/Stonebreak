package com.stonebreak.rendering.sbo;

import com.openmason.engine.format.mesh.ParsedMeshData;
import com.openmason.engine.voxel.stamp.BlockStamps;
import com.openmason.engine.voxel.stamp.DisplayMesh;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.RenderLayer;
import com.stonebreak.blocks.anim.AnimatedBlockRegistry;
import com.stonebreak.rendering.textures.BlockTextureArray;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * What shows a block outside the world: the held item, drops and icons. A block that is not a cube in the world shows its
 * SBO's model, with the texture layers it has there; every other one a cube.
 */
public class SBOHandMeshRegistry implements AutoCloseable {

    private static final Logger logger = LoggerFactory.getLogger(SBOHandMeshRegistry.class);

    private final BlockTextureArray textureArray;
    private final Map<BlockType, DisplayMesh> models = new HashMap<>();
    /** Built when they are first asked for. */
    private final Map<BlockType, DisplayMesh> cubes = new HashMap<>();
    /** Blocks drawn with alpha test: flowers, pane / X models and CUTOUT-layer shaped models. */
    private final Set<BlockType> cutoutMeshBlocks = new HashSet<>();

    public SBOHandMeshRegistry(BlockTextureArray textureArray) {
        this.textureArray = textureArray;
    }

    /**
     * Builds the models of all SBO blocks that are not plain cubes: flowers (cross planes), animated blocks (doors, the
     * campfire) and every shaped block (stairs, stalagmites, chests, racks…). What was built before goes.
     *
     * @param bridge the populated SBO bridge
     * @param stamps the baked world stamps, or null; a block whose default stamp leaves a side open is shaped
     * @return number of meshes built
     */
    public int buildMeshes(SBOBlockBridge bridge, BlockStamps stamps) {
        close();
        for (BlockType type : BlockType.values()) {
            if (!bridge.isSBOBlock(type)) continue;
            ParsedMeshData mesh = bridge.getSBODefinition(type).meshData();
            // A stalagmite item is always a size-1 stalagmite, which is the SBO's default model - so drops, icons and the
            // held item show that shape.
            boolean multiFace = AnimatedBlockRegistry.isAnimatedType(type) || type.collidesByModel()
                    || type == BlockType.LIMESTONE_STALAGMITE || type == BlockType.CACTUS || isShaped(stamps, type);
            // Pane and X models (saplings) display like flowers: the flat model, not a cube.
            if (!multiFace && !type.isFlower() && !BlockStamps.isUpright(mesh)) continue;
            if (mesh == null || !mesh.hasGeometry() || mesh.indices() == null) {
                logger.debug("No SBO geometry for {} — it shows as a cube", type);
                continue;
            }
            models.put(type, DisplayMesh.model(mesh, textureArray.tiles(), type.getId(), !multiFace));
            // See-through texels (a rack's gaps, a flower) need alpha test.
            if (!multiFace || type.getRenderLayer() == RenderLayer.CUTOUT) cutoutMeshBlocks.add(type);
        }
        logger.info("SBO hand mesh registry: built {} meshes", models.size());
        return models.size();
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

    /** Cube-like blocks with detail (ore nuggets) fill every side and stay cubes. */
    private static boolean isShaped(BlockStamps stamps, BlockType type) {
        int own = stamps == null ? BlockStamps.NONE : stamps.find(type.getId(), null);
        return own != BlockStamps.NONE && stamps.occludes(own) != BlockStamps.ALL_SIDES;
    }

    /** The block's model, or its cube when it has none. GL thread. */
    public DisplayMesh getMesh(BlockType type) {
        DisplayMesh model = models.get(type);
        return model != null ? model
                : cubes.computeIfAbsent(type, t -> DisplayMesh.cube(textureArray.tiles(), t.getId()));
    }

    /**
     * True when the block's display mesh has transparent cut-outs (a flower,
     * a pane / X model, a CUTOUT-layer shaped model), so it must be drawn
     * with alpha test.
     */
    public boolean isCutoutMesh(BlockType type) {
        return cutoutMeshBlocks.contains(type);
    }

    @Override
    public void close() {
        models.values().forEach(DisplayMesh::close);
        cubes.values().forEach(DisplayMesh::close);
        models.clear();
        cubes.clear();
        cutoutMeshBlocks.clear();
    }
}
