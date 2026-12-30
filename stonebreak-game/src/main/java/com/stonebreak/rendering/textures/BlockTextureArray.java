package com.stonebreak.rendering.textures;

import com.openmason.engine.format.mesh.ParsedFaceMapping;
import com.openmason.engine.format.mesh.ParsedMaterialData;
import com.openmason.engine.format.omo.OMOReader;
import com.openmason.engine.voxel.stamp.BlockStamps;
import com.openmason.engine.voxel.tiles.BlockTiles;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.rendering.sbo.SBOBlockBridge;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The texture array blocks are drawn from: which of an SBO's materials each block face shows, and the tiles that come
 * from no SBO. Decoding, sharing equal tiles, the GL texture and the layer table are the engine's {@link BlockTiles}.
 *
 * <p>A layer is one {@value #TILE}x{@value #TILE} tile, so a face's UVs run 0..1 and nothing bleeds between tiles. Layer 0
 * is the magenta error tile. Water has a tile of its own for icons and distant sea; near water is drawn by the
 * WaterRenderer.
 */
public class BlockTextureArray {

    private static final Logger logger = LoggerFactory.getLogger(BlockTextureArray.class);

    /** Edge length in pixels of every layer. */
    public static final int TILE = 16;

    private final BlockTiles tiles = new BlockTiles(TILE);

    /**
     * Builds the array and its GL texture. GL thread.
     *
     * @param bridge the initialised SBO block bridge, or null: then every block has the error tile
     */
    public BlockTextureArray(SBOBlockBridge bridge) {
        this(bridge, true);
    }

    /** @param texture false for the layer table alone, without GL */
    BlockTextureArray(SBOBlockBridge bridge, boolean texture) {
        fill(bridge);
        if (texture) tiles.commit();
        else tiles.commitWithoutTexture();
        logger.info("BlockTextureArray built: {} layers, GL id {}", tiles.layerCount(), tiles.texture());
    }

    /**
     * Hot reload: fills the same GL texture from the blocks as they are now. When it fails, the blocks stay as they were.
     * GL thread.
     *
     * @return true when a block's face sits in another layer than before, so meshes made earlier are wrong
     */
    public boolean rebuild(SBOBlockBridge bridge) {
        fill(bridge);
        return tiles.commit();
    }

    // Layers are numbered as they are first asked for: keep the order of these calls.
    private void fill(SBOBlockBridge bridge) {
        tiles.begin();
        tiles.uniqueLayer(tiles.image(errorTile(), TILE, TILE)); // BlockTiles.MISSING_LAYER
        for (BlockType block : BlockType.values()) {
            SBOParseResult sbo = bridge == null ? null : bridge.getSBODefinition(block);
            if (sbo == null || block == BlockType.AIR || block == BlockType.WATER) continue;
            Map<Integer, Integer> images = images(block, sbo.materials());
            addFaces(block, null, sbo.faceMappings(), images, defaultImage(sbo.faceMappings(), images));
            for (Map.Entry<String, OMOReader.ReadResult> state : sbo.stateOmoData().entrySet()) {
                OMOReader.ReadResult model = state.getValue();
                if (model == null) continue;
                // A side the state maps nothing to keeps the block's layer.
                addFaces(block, state.getKey(), model.faceMappings(), images(block, model.materials()), BlockTiles.NONE);
            }
        }
        int water = tiles.uniqueLayer(tiles.image(waterTile(), TILE, TILE));
        tiles.faces(BlockType.WATER.getId(), null, new int[] {water, water, water, water, water, water});
    }

    /** The images of a model's materials, by material id. */
    private Map<Integer, Integer> images(BlockType block, List<ParsedMaterialData> materials) {
        Map<Integer, Integer> images = new HashMap<>();
        if (materials == null) return images;
        for (ParsedMaterialData material : materials) {
            byte[] png = material.texturePng();
            if (png == null || png.length == 0) continue; // a tint without a texture
            int image = tiles.image(png);
            if (image == BlockTiles.NONE) {
                logger.error("{}: the texture of material '{}' (id={}) cannot be read", block.name(), material.name(),
                    material.materialId());
            } else {
                images.put(material.materialId(), image);
            }
        }
        return images;
    }

    /** What a side without a material of its own shows: the first mapped material, as cross-plane blocks need. */
    private static int defaultImage(List<ParsedFaceMapping> mappings, Map<Integer, Integer> images) {
        for (ParsedFaceMapping mapping : mappings) {
            Integer image = images.get(mapping.materialId());
            if (image != null) return image;
        }
        return images.isEmpty() ? BlockTiles.NONE : images.values().iterator().next();
    }

    /**
     * The layers of a model's faces. A shaped model's detail has face ids past the six sides, each with a material of its
     * own; a face whose material has no texture (the cactus's thorn tints) shows the side it looks to.
     */
    private void addFaces(BlockType block, String state, List<ParsedFaceMapping> mappings, Map<Integer, Integer> images,
                          int defaultImage) {
        if (mappings == null) return;
        Map<Integer, Integer> materialOf = new HashMap<>();
        int[] faces = new int[mappings.size()], layers = new int[mappings.size()];
        int count = 0;
        for (ParsedFaceMapping mapping : mappings) {
            materialOf.put(mapping.faceId(), mapping.materialId()); // the last mapping of a face counts
            Integer image = images.get(mapping.materialId());
            if (image == null) continue;
            faces[count] = mapping.faceId();
            layers[count++] = tiles.layer(image);
        }
        tiles.authoredFaces(block.getId(), state, Arrays.copyOf(faces, count), Arrays.copyOf(layers, count));

        int[] sides = new int[6];
        for (int side = 0; side < 6; side++) {
            int image = images.getOrDefault(materialOf.get(BlockStamps.cubeFace(side)), defaultImage);
            sides[side] = image == BlockTiles.NONE ? BlockTiles.NONE : tiles.layer(image);
        }
        tiles.faces(block.getId(), state, sides);
    }

    // ---- lookups: any thread -------------------------------------------------------------------------------------------

    /** The engine's table of them, which the block stamps and display meshes read. */
    public BlockTiles tiles() {
        return tiles;
    }

    /** Number of layers in the array. */
    public int getLayerCount() {
        return tiles.layerCount();
    }

    /** The GL texture, for passes that bind it themselves. */
    public int textureId() {
        return tiles.texture();
    }

    /** Binds the texture array to the currently active texture unit. */
    public void bind() {
        GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, tiles.texture());
    }

    /**
     * Layer of a block's side.
     *
     * @param face MMS face index (0=top,1=bottom,2=north,3=south,4=east,5=west)
     */
    public int getBlockFaceLayer(BlockType block, int face) {
        return getBlockFaceLayer(block, null, face);
    }

    /** Layer of a block's side in a named state; one the state says nothing about has the block's. */
    public int getBlockFaceLayer(BlockType block, String stateName, int face) {
        return block == null ? BlockTiles.MISSING_LAYER : tiles.layerOf(block.getId(), stateName, face);
    }

    /**
     * Layer of a face by its authored id, which can exceed the six sides: its own material's, or when that has no
     * texture the layer of {@code mmsFace}, the side it looks to.
     */
    public float getBlockFaceLayerForAuthoredFace(BlockType block, String stateName, int authoredFaceId, int mmsFace) {
        return block == null ? BlockTiles.MISSING_LAYER
            : tiles.layerOfAuthored(block.getId(), stateName, authoredFaceId, mmsFace);
    }

    /** Layer of the magenta error tile. */
    public int getErrorLayer() {
        return BlockTiles.MISSING_LAYER;
    }

    /** A layer's R, G, B, A bytes, top row first. */
    byte[] pixels(int layer) {
        return tiles.pixels(layer);
    }

    // ---- tiles that come from no SBO -------------------------------------------------------------------------------------

    private static int[] errorTile() {
        int[] argb = new int[TILE * TILE];
        for (int i = 0; i < argb.length; i++) {
            argb[i] = (i % TILE / 4 + i / TILE / 4) % 2 == 0 ? 0xFFFF00FF : 0xFF000000;
        }
        return argb;
    }

    /** Waves that tile seamlessly. */
    private static int[] waterTile() {
        final float f1 = (float) (Math.PI * 2.0) * 2.0f, f2 = f1 * 2.0f, f3 = f2 * 2.0f;
        int[] argb = new int[TILE * TILE];
        for (int i = 0; i < argb.length; i++) {
            float x = i % TILE / (float) TILE, y = i / TILE / (float) TILE;
            float primary = (float) (Math.sin(x * f1) * Math.cos(y * f1 * 0.8f));
            float secondary = (float) (Math.sin(x * f2 + y * f1 * 1.5f) * 0.3f);
            float tertiary = (float) (Math.sin(x * f3) * Math.cos(y * f3 * 0.75f) * 0.1f);
            float height = (primary + secondary + tertiary) * 0.15f;
            float foam = Math.max(0, height * 2.0f);
            float brightness = 0.8f + height * 0.5f;
            float depth = 0.7f + height * 0.3f;
            float caustic = (float) (Math.sin(x * f3 * 1.5f) * Math.cos(y * f3 * 1.2f) * 0.15f);
            int r = (int) (40 + foam * 60 + caustic * 10);
            int g = (int) (110 + depth * 40 + brightness * 20 + caustic * 15);
            int b = (int) (200 + depth * 30 + brightness * 15);
            int a = (int) (150 + height * 40 + foam * 30);
            argb[i] = (a & 0xFF) << 24 | (r & 0xFF) << 16 | (g & 0xFF) << 8 | b & 0xFF;
        }
        return argb;
    }
}
