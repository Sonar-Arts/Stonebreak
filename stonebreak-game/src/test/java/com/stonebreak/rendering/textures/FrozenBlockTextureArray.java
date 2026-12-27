package com.stonebreak.rendering.textures;

import com.openmason.engine.format.mesh.ParsedFaceMapping;
import com.openmason.engine.format.mesh.ParsedMaterialData;
import com.openmason.engine.format.omo.OMOReader;
import com.stonebreak.format.sbo.SBOParseResult;
import com.openmason.engine.voxel.stamp.render.StampFaceConventions;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.rendering.sbo.SBOBlockBridge;
import org.lwjgl.BufferUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * The Java texture-array builder as it was before the native one (OpenMason #189), without its GL calls. The parity
 * test's reference: never edit it.
 */
final class FrozenBlockTextureArray {

    private static final Logger logger = LoggerFactory.getLogger(FrozenBlockTextureArray.class);

    /** Edge length in pixels of every texture-array layer. */
    public static final int TILE = 16;
    private static final int TILE_PIXELS = TILE * TILE;
    private static final int TILE_BYTES = TILE_PIXELS * 4;

    /** ARGB pixels of every layer. */
    List<int[]> layers;
    private int layerCount;
    private int errorLayer;
    private int waterLayer;

    /** Per-block 6-element face→layer table (MMS face order: top,bottom,N,S,E,W). */
    private final Map<BlockType, int[]> blockFaceLayers = new IdentityHashMap<>();
    /** Per-state face-layer overrides. {@code (blockType, stateName) → 6 layer indices}.
     *  Missing entries fall back to {@link #blockFaceLayers}. */
    private final Map<BlockType, Map<String, int[]>> stateBlockFaceLayers = new IdentityHashMap<>();
    /**
     * Per-block authored-face→layer table: a triangle's ORIGINAL authored face id
     * (which can exceed the six MMS faces — a shaped model with 3D detail carries
     * per-triangle authored ids past 5) → the layer of the material that face is
     * mapped to. Interior geometry rides its own material's layer instead of
     * borrowing the geometric MMS face's side texture. Missing entries fall back
     * to {@link #blockFaceLayers}.
     */
    private final Map<BlockType, Map<Integer, Float>> authoredFaceLayers = new IdentityHashMap<>();
    /** Per-state authored-face overrides. {@code (blockType, stateName) → authored-face → layer}. */
    private final Map<BlockType, Map<String, Map<Integer, Float>>> stateAuthoredFaceLayers = new IdentityHashMap<>();

    /**
     * Builds the block texture array from all SBO-backed blocks.
     *
     * @param bridge the initialised SBO block bridge (may be {@code null} —
     *               then every block resolves to the error layer)
     */
    public FrozenBlockTextureArray(SBOBlockBridge bridge) {
        fill(bridge);
    }

    private void fill(SBOBlockBridge bridge) {
        FrozenSBOTextureExtractor extractor = new FrozenSBOTextureExtractor();

        // Distinct layers accumulate here; index in this list == layer index.
        List<int[]> layers = new ArrayList<>();
        // Content de-duplication: pixel-hash → list of candidate layer indices.
        Map<Integer, List<Integer>> dedup = new HashMap<>();

        // Layer 0: magenta/black error texture.
        this.errorLayer = layers.size();
        layers.add(makeErrorTile());

        // Resolve every block's six faces.
        for (BlockType block : BlockType.values()) {
            if (block == BlockType.AIR) {
                continue;
            }
            int[] faceLayers = new int[6];
            if (block == BlockType.WATER) {
                Arrays.fill(faceLayers, -1); // patched to waterLayer below
                blockFaceLayers.put(block, faceLayers);
                continue;
            }
            FaceResolution resolution = resolveFaceImages(block, bridge, extractor, layers, dedup);
            BufferedImage[] faces = resolution.faces();
            for (int f = 0; f < 6; f++) {
                int[] px = (faces[f] != null) ? toTile(faces[f]) : null;
                if (px == null) {
                    faceLayers[f] = errorLayer;
                } else {
                    faceLayers[f] = internLayer(px, layers, dedup);
                }
            }
            blockFaceLayers.put(block, faceLayers);
            // Authored-face layers: interior geometry's triangles ride their own
            // material's layer (via the triangle's authored face id) — recorded
            // here so state-aware emit picks them up.
            if (!resolution.authoredFaceLayers().isEmpty()) {
                authoredFaceLayers.put(block, resolution.authoredFaceLayers());
                logger.info("Registered {} authored-face layer(s) for {}",
                        resolution.authoredFaceLayers().size(), block.name());
            }

            // SBO 1.3+ state variants: for each named state (e.g. "Lit"), the
            // variant carries its own materials list inside its embedded OMO.
            // Resolve its faces with the variant's mappings and intern them as
            // additional layers so state-aware emit can pick them up.
            SBOParseResult sbo = (bridge != null) ? bridge.getSBODefinition(block) : null;
            if (sbo != null && sbo.hasStates() && !sbo.stateOmoData().isEmpty()) {
                Map<String, int[]> perStateLayers = new HashMap<>();
                Map<String, Map<Integer, Float>> perStateAuthored = new HashMap<>();
                for (Map.Entry<String, OMOReader.ReadResult> e : sbo.stateOmoData().entrySet()) {
                    String stateName = e.getKey();
                    OMOReader.ReadResult variant = e.getValue();
                    if (variant == null) continue;
                    FaceResolution variantResolution = resolveVariantFaceImages(variant, faces, layers, dedup);
                    BufferedImage[] variantFaces = variantResolution.faces();
                    int[] variantLayers = new int[6];
                    boolean anyDifferent = false;
                    for (int f = 0; f < 6; f++) {
                        BufferedImage img = variantFaces[f];
                        int[] px = (img != null) ? toTile(img) : null;
                        if (px == null) {
                            variantLayers[f] = faceLayers[f]; // fall back to base
                        } else {
                            int layer = internLayer(px, layers, dedup);
                            variantLayers[f] = layer;
                            if (layer != faceLayers[f]) anyDifferent = true;
                        }
                    }
                    if (anyDifferent) {
                        perStateLayers.put(stateName, variantLayers);
                    }
                    if (!variantResolution.authoredFaceLayers().isEmpty()) {
                        perStateAuthored.put(stateName, variantResolution.authoredFaceLayers());
                    }
                }
                if (!perStateLayers.isEmpty()) {
                    stateBlockFaceLayers.put(block, perStateLayers);
                    logger.info("Registered {} state-variant texture set(s) for {}",
                            perStateLayers.size(), block.name());
                }
                if (!perStateAuthored.isEmpty()) {
                    stateAuthoredFaceLayers.put(block, perStateAuthored);
                }
            }
        }

        // Dedicated mutable WATER layer (never de-duplicated).
        this.waterLayer = layers.size();
        layers.add(generateWaterTile(0.0f));
        int[] waterFaces = blockFaceLayers.get(BlockType.WATER);
        if (waterFaces != null) {
            Arrays.fill(waterFaces, waterLayer);
        }

        this.layerCount = layers.size();

        this.layers = layers;
    }

    // ------------------------------------------------------------------
    // Layer resolution
    // ------------------------------------------------------------------

    /** Per-block face resolution: the six MMS face images plus the authored-face→layer table. */
    private record FaceResolution(BufferedImage[] faces, Map<Integer, Float> authoredFaceLayers) {}

    /**
     * Resolve the six face images of an SBO block, mirroring the per-face
     * material lookup the legacy {@code SBOTextureIntegrator} performed — and
     * record the authored-face→layer table for interior geometry: every face
     * mapping past the six MMS faces (a shaped model's 3D detail) interns its
     * mapped material as an additional layer so the detail triangles ride their
     * own material instead of borrowing the block's side texture.
     */
    private FaceResolution resolveFaceImages(BlockType block, SBOBlockBridge bridge,
                                             FrozenSBOTextureExtractor extractor,
                                             List<int[]> layers, Map<Integer, List<Integer>> dedup) {
        BufferedImage[] faces = new BufferedImage[6];
        if (bridge == null || !bridge.isSBOBlock(block)) {
            return new FaceResolution(faces, Map.of());
        }
        SBOParseResult sbo = bridge.getSBODefinition(block);
        if (sbo == null) {
            return new FaceResolution(faces, Map.of());
        }

        Map<Integer, BufferedImage> materialTextures = extractor.extractMaterialTexturesByMaterialId(sbo);
        BufferedImage defaultTexture = extractor.extractDefaultTexture(sbo);

        if (materialTextures.isEmpty() && defaultTexture == null) {
            List<BufferedImage> flat = extractor.extractMaterialTextures(sbo);
            if (!flat.isEmpty()) {
                defaultTexture = flat.getFirst();
            }
        }
        // Prefer a face-mapped material as the default for cross-plane blocks.
        if (defaultTexture == null && !materialTextures.isEmpty()) {
            for (ParsedFaceMapping mapping : sbo.faceMappings()) {
                BufferedImage mapped = materialTextures.get(mapping.materialId());
                if (mapped != null) {
                    defaultTexture = mapped;
                    break;
                }
            }
            if (defaultTexture == null) {
                defaultTexture = materialTextures.values().iterator().next();
            }
        }

        Map<Integer, Integer> faceToMaterialId = new HashMap<>();
        for (ParsedFaceMapping mapping : sbo.faceMappings()) {
            faceToMaterialId.put(mapping.faceId(), mapping.materialId());
        }

        for (int mmsFace = 0; mmsFace < 6; mmsFace++) {
            String faceName = StampFaceConventions.mmsToAtlasName(mmsFace);
            int gmrFaceId = StampFaceConventions.atlasNameToGmr(faceName);
            BufferedImage faceTexture = null;
            if (gmrFaceId >= 0) {
                Integer materialId = faceToMaterialId.get(gmrFaceId);
                if (materialId != null) {
                    faceTexture = materialTextures.get(materialId);
                }
            }
            if (faceTexture == null) {
                faceTexture = defaultTexture;
            }
            faces[mmsFace] = faceTexture;
        }

        // Authored-face→layer table: EVERY mapping (not just the six MMS faces)
        // — a shaped model's detail faces carry authored ids past 5, each mapped
        // to its own material. Materials without embedded PNG bytes (e.g. the
        // cactus's black-tint thorn tints) are skipped — those faces fall back
        // to the geometric MMS face's layer.
        // Last mapping wins for a duplicated face id, exactly like faceToMaterialId
        // above — the flush and interior halves of one face must agree.
        Map<Integer, Float> authoredFaceLayers = new HashMap<>();
        for (ParsedFaceMapping mapping : sbo.faceMappings()) {
            BufferedImage mapped = materialTextures.get(mapping.materialId());
            if (mapped == null) {
                continue;
            }
            float layer = internLayer(toTile(mapped), layers, dedup);
            authoredFaceLayers.put(mapping.faceId(), layer);
        }
        return new FaceResolution(faces, authoredFaceLayers);
    }

    /**
     * Resolve the six face images for an SBO state variant. The variant's
     * embedded OMO carries its own materials list and faceMappings — we use
     * those to look up per-face textures. Faces not remapped by the variant
     * fall back to {@code baseFaces}.
     */
    private FaceResolution resolveVariantFaceImages(OMOReader.ReadResult variant,
                                                    BufferedImage[] baseFaces,
                                                    List<int[]> layers, Map<Integer, List<Integer>> dedup) {
        BufferedImage[] faces = new BufferedImage[6];

        Map<Integer, BufferedImage> materialTextures = new HashMap<>();
        if (variant.materials() != null) {
            for (ParsedMaterialData mat : variant.materials()) {
                byte[] png = mat.texturePng();
                if (png == null || png.length == 0) continue;
                try {
                    BufferedImage img = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(png));
                    if (img != null) materialTextures.put(mat.materialId(), img);
                } catch (java.io.IOException ignored) {
                    // Skip undecodable material — variant face falls back to base.
                }
            }
        }

        Map<Integer, Integer> faceToMaterialId = new HashMap<>();
        if (variant.faceMappings() != null) {
            for (ParsedFaceMapping mapping : variant.faceMappings()) {
                faceToMaterialId.put(mapping.faceId(), mapping.materialId());
            }
        }

        for (int mmsFace = 0; mmsFace < 6; mmsFace++) {
            String faceName = StampFaceConventions.mmsToAtlasName(mmsFace);
            int gmrFaceId = StampFaceConventions.atlasNameToGmr(faceName);
            BufferedImage faceTexture = null;
            if (gmrFaceId >= 0) {
                Integer materialId = faceToMaterialId.get(gmrFaceId);
                if (materialId != null) {
                    faceTexture = materialTextures.get(materialId);
                }
            }
            if (faceTexture == null) {
                faceTexture = baseFaces[mmsFace]; // variant didn't override this face
            }
            faces[mmsFace] = faceTexture;
        }

        // Authored-face→layer table for the variant's interior geometry, the
        // same rule the base block records.
        Map<Integer, Float> authoredFaceLayers = new HashMap<>();
        if (variant.faceMappings() != null) {
            for (ParsedFaceMapping mapping : variant.faceMappings()) {
                BufferedImage mapped = materialTextures.get(mapping.materialId());
                if (mapped == null) {
                    continue;
                }
                float layer = internLayer(toTile(mapped), layers, dedup);
                authoredFaceLayers.put(mapping.faceId(), layer);
            }
        }
        return new FaceResolution(faces, authoredFaceLayers);
    }

    /** Intern a tile by pixel content, returning an existing or fresh layer index. */
    private static int internLayer(int[] px, List<int[]> layers, Map<Integer, List<Integer>> dedup) {
        int hash = Arrays.hashCode(px);
        List<Integer> candidates = dedup.computeIfAbsent(hash, k -> new ArrayList<>());
        for (int layer : candidates) {
            if (Arrays.equals(layers.get(layer), px)) {
                return layer;
            }
        }
        int layer = layers.size();
        layers.add(px);
        candidates.add(layer);
        return layer;
    }

    /** Decode a {@link BufferedImage} into a 16x16 ARGB int array, scaling if needed. */
    private static int[] toTile(BufferedImage img) {
        BufferedImage scaled = img;
        if (img.getWidth() != TILE || img.getHeight() != TILE) {
            scaled = new BufferedImage(TILE, TILE, BufferedImage.TYPE_INT_ARGB);
            var g = scaled.createGraphics();
            g.drawImage(img, 0, 0, TILE, TILE, null);
            g.dispose();
        }
        int[] px = new int[TILE_PIXELS];
        scaled.getRGB(0, 0, TILE, TILE, px, 0, TILE);
        return px;
    }

    private static int[] makeErrorTile() {
        int[] px = new int[TILE_PIXELS];
        for (int y = 0; y < TILE; y++) {
            for (int x = 0; x < TILE; x++) {
                boolean magenta = ((x / 4) + (y / 4)) % 2 == 0;
                px[y * TILE + x] = magenta ? 0xFFFF00FF : 0xFF000000;
            }
        }
        return px;
    }

    // ------------------------------------------------------------------
    // Public API
    // ------------------------------------------------------------------

    /** Number of layers in the array. */
    public int getLayerCount() {
        return layerCount;
    }

    /**
     * Layer index for a block face.
     *
     * @param block the block type
     * @param face  MMS face index (0=top,1=bottom,2=north,3=south,4=east,5=west)
     */
    public int getBlockFaceLayer(BlockType block, int face) {
        int[] faces = (block == null) ? null : blockFaceLayers.get(block);
        if (faces == null || face < 0 || face >= 6) {
            return errorLayer;
        }
        return faces[face];
    }

    /**
     * Layer index for a block face with a named state-variant override.
     * Falls back to the base block layer when no variant exists for this
     * state, when the state name is null, or when the face index is invalid.
     */
    public int getBlockFaceLayer(BlockType block, String stateName, int face) {
        if (stateName != null && block != null) {
            Map<String, int[]> byState = stateBlockFaceLayers.get(block);
            if (byState != null) {
                int[] variantFaces = byState.get(stateName);
                if (variantFaces != null && face >= 0 && face < 6) {
                    return variantFaces[face];
                }
            }
        }
        return getBlockFaceLayer(block, face);
    }

    /**
     * Layer index for a triangle's ORIGINAL authored face id (which can exceed
     * the six MMS faces). Interior geometry rides its own material's layer;
     * falls back to the geometric MMS face's layer when the authored face has
     * no mapped material, when no state variant exists for this state, or when
     * the arguments are invalid.
     */
    public float getBlockFaceLayerForAuthoredFace(BlockType block, String stateName,
                                                   int authoredFaceId, int mmsFace) {
        Map<Integer, Float> byFace = null;
        if (stateName != null && block != null) {
            Map<String, Map<Integer, Float>> byState = stateAuthoredFaceLayers.get(block);
            if (byState != null) {
                byFace = byState.get(stateName);
            }
        }
        if (byFace == null && block != null) {
            byFace = authoredFaceLayers.get(block);
        }
        if (byFace != null) {
            Float layer = byFace.get(authoredFaceId);
            if (layer != null) {
                return layer;
            }
        }
        return getBlockFaceLayer(block, stateName, mmsFace);
    }

    /** Layer index of the magenta error texture. */
    public int getErrorLayer() {
        return errorLayer;
    }

    // ------------------------------------------------------------------
    // Water tile generation (ported from the legacy TextureAtlas)
    // ------------------------------------------------------------------

    private static int[] generateWaterTile(float time) {
        ByteBuffer buf = BufferUtils.createByteBuffer(TILE_BYTES);
        fillWaterBuffer(time, buf);
        int[] px = new int[TILE_PIXELS];
        buf.rewind();
        for (int i = 0; i < TILE_PIXELS; i++) {
            int r = buf.get() & 0xFF;
            int g = buf.get() & 0xFF;
            int b = buf.get() & 0xFF;
            int a = buf.get() & 0xFF;
            px[i] = (a << 24) | (r << 16) | (g << 8) | b;
        }
        return px;
    }

    /** Fills an RGBA buffer with one animated, seamlessly-tiling water frame. */
    private static void fillWaterBuffer(float time, ByteBuffer buffer) {
        buffer.clear();
        final float WAVE_SPEED = 1.5f;
        final float WAVE_AMPLITUDE = 0.15f;
        final float PI2 = (float) (Math.PI * 2.0);
        final float f1 = PI2 * 2.0f;
        final float f2 = PI2 * 4.0f;
        final float f3 = PI2 * 8.0f;

        for (int y = 0; y < TILE; y++) {
            for (int x = 0; x < TILE; x++) {
                float nx = x / (float) TILE;
                float ny = y / (float) TILE;

                float primary = (float) (Math.sin(nx * f1 + time * WAVE_SPEED)
                        * Math.cos(ny * f1 * 0.8f + time * WAVE_SPEED * 0.9f));
                float secondary = (float) (Math.sin(nx * f2 + ny * f1 * 1.5f + time * WAVE_SPEED * 2.0f) * 0.3f);
                float tertiary = (float) (Math.sin(nx * f3 + time * 3.0f)
                        * Math.cos(ny * f3 * 0.75f + time * 2.5f) * 0.1f);

                float waveHeight = (primary + secondary + tertiary) * WAVE_AMPLITUDE;
                float foam = Math.max(0, waveHeight * 2.0f);
                float brightness = 0.8f + waveHeight * 0.5f;
                float depth = 0.7f + waveHeight * 0.3f;
                float caustic = (float) (Math.sin(nx * f3 * 1.5f + time * 2.0f)
                        * Math.cos(ny * f3 * 1.2f + time * 1.8f) * 0.15f);

                buffer.put((byte) (40 + foam * 60 + caustic * 10));
                buffer.put((byte) (110 + depth * 40 + brightness * 20 + caustic * 15));
                buffer.put((byte) (200 + depth * 30 + brightness * 15));
                buffer.put((byte) (150 + waveHeight * 40 + foam * 30));
            }
        }
        buffer.flip();
    }
}
