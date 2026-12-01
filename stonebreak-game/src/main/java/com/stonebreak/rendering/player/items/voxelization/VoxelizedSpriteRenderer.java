package com.stonebreak.rendering.player.items.voxelization;

import com.openmason.engine.rendering.sprite.VoxelData;
import com.openmason.engine.rendering.sprite.VoxelMesh;
import com.stonebreak.items.ItemType;
import com.openmason.engine.rendering.shaders.ShaderProgram;
import org.joml.Vector4f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Handles rendering of voxelized 3D sprite representations.
 * Manages mesh caching and OpenGL rendering state for 3D sprite projections.
 */
public class VoxelizedSpriteRenderer {

    private static final Logger logger = LoggerFactory.getLogger(VoxelizedSpriteRenderer.class);

    private final ShaderProgram shaderProgram;

    // Cache for voxel meshes — keyed by (itemType, state) so SBO 1.3+ items
    // with multiple states (e.g. empty/water/milk bucket) cache one mesh per
    // visual variant rather than overwriting the previous one.
    private final Map<SpriteVoxelizer.SpriteKey, VoxelMesh> meshCache = new HashMap<>();

    // Cache for voxelization results (palette + voxel data), same keying.
    private final Map<SpriteVoxelizer.SpriteKey, SpriteVoxelizer.VoxelizationResult> voxelizationCache = new HashMap<>();

    // Raw-to-cooked voxel pairings for food cooking on a campfire, built once per pair.
    private final Map<CookPair, CookBlend> cookBlends = new HashMap<>();

    // OpenGL state tracking for proper restoration
    private boolean previousCullFaceEnabled = false;

    // Hardcoded base translation (updated from debug output final values)
    private static final Vector3f BASE_TRANSLATION = new Vector3f(0.3f, -1.1f, -0.1f);

    // Instance-specific adjustable translation offset (reset to 0,0,0)
    private Vector3f translationAdjustment = new Vector3f(0.0f, 0.0f, 0.0f);

    // Hardcoded base rotation (updated from debug output final values)
    private static final Vector3f BASE_ROTATION = new Vector3f(-23.1f, -38.1f, 21.9f); // degrees (X, Y, Z)

    // Instance-specific adjustable rotation offset (reset to 0,0,0)
    private Vector3f rotationAdjustment = new Vector3f(0.0f, 0.0f, 0.0f); // degrees (X, Y, Z)

    // Hardcoded base scale (updated from debug output final values)
    private static final float BASE_SCALE = 4.0f;

    // Instance-specific adjustable scale multiplier (reset to 1.0 = no change)
    private float scaleAdjustment = 1.0f;

    // Static default instance for backward compatibility with static methods
    private static VoxelizedSpriteRenderer defaultInstance = null;

    /**
     * Creates a new voxelized sprite renderer.
     *
     * @param shaderProgram The shader program to use for rendering
     */
    public VoxelizedSpriteRenderer(ShaderProgram shaderProgram) {
        this.shaderProgram = shaderProgram;
    }

    /**
     * Renders a voxelized sprite for the given item type.
     *
     * @param itemType The item type to render
     */
    public void renderVoxelizedSprite(ItemType itemType) {
        renderVoxelizedSprite(itemType, null);
    }

    /**
     * State-aware variant — renders the voxelized sprite for a specific
     * SBO state. Falls back to the default state when {@code state} is null
     * or unknown.
     */
    public void renderVoxelizedSprite(ItemType itemType, String state) {
        renderVoxelizedSprite(itemType, state, createSpriteTransform());
    }

    /**
     * Renders the sprite mesh under an explicit model transform instead of the in-hand pose, for
     * callers that place the item themselves (items held on entity sockets).
     */
    public void renderVoxelizedSprite(ItemType itemType, String state, Matrix4f spriteTransform) {
        if (!SpriteVoxelizer.isVoxelizable(itemType)) {
            logger.warn("Item type {} is not voxelizable", itemType.getName());
            return;
        }

        SpriteVoxelizer.SpriteKey key = SpriteVoxelizer.SpriteKey.of(itemType, state);

        // Get or create voxel mesh
        VoxelMesh mesh = getOrCreateMesh(key);
        if (mesh == null || !mesh.isCreated()) {
            logger.warn("Failed to create mesh for {}", itemType.getName());
            return;
        }

        setupShaderUniforms();

        Matrix4f originalTransform = getCurrentModelMatrix();
        applyTransformMatrix(spriteTransform);

        setupRenderState();

        bindColorPaletteTexture(itemType);

        renderVoxelsWithColors(key, mesh);

        applyTransformMatrix(originalTransform);

        restoreRenderState();
    }

    /**
     * Draws {@code raw} part-way to {@code cooked}: food cooking on a campfire. {@code doneness}
     * runs 0 (all raw) to 1 (all cooked). Pixels turn at their own pace (a fixed per-pixel scatter,
     * {@link #pixelDoneness}), so the sprite browns unevenly rather than fading as one. A pixel both
     * sprites have blends its colour; one only the raw sprite has drops out, and one only the cooked
     * sprite has appears, halfway through that pixel's own turn — so the shape changes too.
     */
    public void renderCookingSprite(ItemType raw, ItemType cooked, float doneness, Matrix4f spriteTransform) {
        SpriteVoxelizer.SpriteKey rawKey = SpriteVoxelizer.SpriteKey.of(raw);
        SpriteVoxelizer.SpriteKey cookedKey = SpriteVoxelizer.SpriteKey.of(cooked);
        VoxelMesh rawMesh = getOrCreateMesh(rawKey);
        VoxelMesh cookedMesh = getOrCreateMesh(cookedKey);
        if (rawMesh == null || !rawMesh.isCreated()) {
            return;
        }
        if (cookedMesh == null || !cookedMesh.isCreated()) {
            renderVoxelizedSprite(raw, null, spriteTransform);
            return;
        }
        List<VoxelData> rawVoxels = voxelizationCache.get(rawKey).getVoxels();
        List<VoxelData> cookedVoxels = voxelizationCache.get(cookedKey).getVoxels();
        CookBlend blend = cookBlends.computeIfAbsent(new CookPair(rawKey, cookedKey),
                pair -> CookBlend.of(rawVoxels, cookedVoxels));
        float t = Math.max(0.0f, Math.min(1.0f, doneness));

        setupShaderUniforms();
        applyTransformMatrix(spriteTransform);
        setupRenderState();
        bindColorPaletteTexture(raw);

        Vector4f color = new Vector4f();
        rawMesh.bind();
        for (int i = 0; i < rawVoxels.size(); i++) {
            VoxelData voxel = rawVoxels.get(i);
            float local = pixelDoneness(voxel, t);
            int match = blend.cookedAt()[i];
            if (match < 0) {
                if (local >= 0.5f) {
                    continue; // a raw-only pixel, cooked away
                }
                drawVoxel(i, unpack(voxel.getOriginalRGBA(), color));
            } else {
                drawVoxel(i, mix(voxel.getOriginalRGBA(), cookedVoxels.get(match).getOriginalRGBA(), local, color));
            }
        }
        rawMesh.unbind();

        cookedMesh.bind();
        for (int j : blend.cookedOnly()) {
            VoxelData voxel = cookedVoxels.get(j);
            if (pixelDoneness(voxel, t) >= 0.5f) {
                drawVoxel(j, unpack(voxel.getOriginalRGBA(), color));
            }
        }
        cookedMesh.unbind();

        applyTransformMatrix(getCurrentModelMatrix());
        restoreRenderState();
    }

    /** The share of a pixel's turn the whole sprite spreads its start over; the rest is the turn. */
    private static final float COOK_SCATTER = 0.6f;

    /** How far one pixel is from raw (0) to cooked (1) when the sprite is {@code t} done. */
    static float pixelDoneness(VoxelData voxel, float t) {
        int px = Math.round(voxel.getPosition().x / SpriteVoxelizer.getSpriteScale());
        int py = Math.round(voxel.getPosition().y / SpriteVoxelizer.getSpriteScale());
        int h = px * 73856093 ^ py * 19349663;
        h ^= h >>> 13;
        h *= 0x5bd1e995;
        h ^= h >>> 15;
        float start = ((h & 0xFFFF) / 65535.0f) * COOK_SCATTER;
        float x = Math.max(0.0f, Math.min(1.0f, (t - start) / (1.0f - COOK_SCATTER)));
        return x * x * (3.0f - 2.0f * x);
    }

    private static Vector4f unpack(int argb, Vector4f dest) {
        return dest.set(((argb >> 16) & 0xFF) / 255.0f, ((argb >> 8) & 0xFF) / 255.0f,
                (argb & 0xFF) / 255.0f, ((argb >>> 24) & 0xFF) / 255.0f);
    }

    private static Vector4f mix(int fromArgb, int toArgb, float t, Vector4f dest) {
        float r = ((fromArgb >> 16) & 0xFF) + (((toArgb >> 16) & 0xFF) - ((fromArgb >> 16) & 0xFF)) * t;
        float g = ((fromArgb >> 8) & 0xFF) + (((toArgb >> 8) & 0xFF) - ((fromArgb >> 8) & 0xFF)) * t;
        float b = (fromArgb & 0xFF) + ((toArgb & 0xFF) - (fromArgb & 0xFF)) * t;
        float a = ((fromArgb >>> 24) & 0xFF) + (((toArgb >>> 24) & 0xFF) - ((fromArgb >>> 24) & 0xFF)) * t;
        return dest.set(r / 255.0f, g / 255.0f, b / 255.0f, a / 255.0f);
    }

    /** Draws voxel {@code index} of the bound mesh — all six faces — in {@code color}. */
    private void drawVoxel(int index, Vector4f color) {
        shaderProgram.setUniform("u_color", color);
        int indicesPerVoxel = 6 * 6;
        GL11.glDrawElements(GL11.GL_TRIANGLES, indicesPerVoxel, GL11.GL_UNSIGNED_INT,
                (long) index * indicesPerVoxel * Integer.BYTES);
    }

    private record CookPair(SpriteVoxelizer.SpriteKey raw, SpriteVoxelizer.SpriteKey cooked) {}

    /**
     * Which cooked voxel sits on each raw voxel's pixel ({@code cookedAt}, -1 for none), and the
     * cooked voxels on pixels the raw sprite leaves empty. Pixels are matched by position, not
     * texel, so sprites of different sizes still line up on their shared centre.
     */
    private record CookBlend(int[] cookedAt, int[] cookedOnly) {
        static CookBlend of(List<VoxelData> raw, List<VoxelData> cooked) {
            Map<Long, Integer> cookedByPixel = new HashMap<>();
            for (int j = 0; j < cooked.size(); j++) {
                cookedByPixel.put(pixelOf(cooked.get(j)), j);
            }
            int[] cookedAt = new int[raw.size()];
            boolean[] matched = new boolean[cooked.size()];
            for (int i = 0; i < raw.size(); i++) {
                Integer j = cookedByPixel.get(pixelOf(raw.get(i)));
                cookedAt[i] = j == null ? -1 : j;
                if (j != null) {
                    matched[j] = true;
                }
            }
            int[] only = new int[cooked.size()];
            int n = 0;
            for (int j = 0; j < cooked.size(); j++) {
                if (!matched[j]) {
                    only[n++] = j;
                }
            }
            return new CookBlend(cookedAt, java.util.Arrays.copyOf(only, n));
        }

        private static long pixelOf(VoxelData v) {
            long px = Math.round(v.getPosition().x / SpriteVoxelizer.getSpriteScale());
            long py = Math.round(v.getPosition().y / SpriteVoxelizer.getSpriteScale());
            return (px << 32) ^ (py & 0xFFFFFFFFL);
        }
    }

    /**
     * Gets or creates a voxel mesh for the given item type.
     */
    private VoxelMesh getOrCreateMesh(SpriteVoxelizer.SpriteKey key) {
        if (meshCache.containsKey(key)) {
            return meshCache.get(key);
        }

        SpriteVoxelizer.VoxelizationResult result;
        if (voxelizationCache.containsKey(key)) {
            result = voxelizationCache.get(key);
        } else {
            result = SpriteVoxelizer.voxelizeSpriteWithPalette(key.itemType(), key.state());
            voxelizationCache.put(key, result);
        }

        if (!result.isValid()) {
            logger.warn("No valid voxelization data available for {} - cannot create mesh",
                    key.itemType().getName());
            return null;
        }

        VoxelMesh mesh = new VoxelMesh();
        mesh.createMesh(result.getVoxels(), SpriteVoxelizer.getDefaultVoxelSize());
        meshCache.put(key, mesh);
        return mesh;
    }

    /**
     * Sets up shader uniforms for voxel rendering.
     */
    private void setupShaderUniforms() {
        // Enable solid color mode since we'll be rendering each voxel with its own color
        shaderProgram.setUniform("u_useSolidColor", true);
        shaderProgram.setUniform("u_isText", false);
        shaderProgram.setUniform("u_transformUVsForItem", false);

        // Enable UI element mode to disable water waves for held items
        shaderProgram.setUniform("u_isUIElement", true);

        // Color will be set per voxel during rendering
    }

    /**
     * Sets up OpenGL rendering state for voxel sprites.
     */
    private void setupRenderState() {
        // Save current face culling state
        previousCullFaceEnabled = GL11.glIsEnabled(GL11.GL_CULL_FACE);

        // Enable blending for transparency
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);

        // Enable depth testing for proper 3D rendering
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glDepthFunc(GL11.GL_LESS);

        // Enable back face culling for performance (we generated proper normals)
        GL11.glEnable(GL11.GL_CULL_FACE);
        GL11.glCullFace(GL11.GL_BACK);
        GL11.glFrontFace(GL11.GL_CCW);
    }

    /**
     * Renders each voxel with its individual color using solid color mode.
     */
    private void renderVoxelsWithColors(SpriteVoxelizer.SpriteKey key, VoxelMesh mesh) {
        SpriteVoxelizer.VoxelizationResult result = voxelizationCache.get(key);
        if (result == null || result.getVoxels().isEmpty()) {
            return;
        }

        mesh.bind();

        // Render each voxel with its own color
        List<VoxelData> voxels = result.getVoxels();
        Vector4f color = new Vector4f();
        for (int i = 0; i < voxels.size(); i++) {
            drawVoxel(i, unpack(voxels.get(i).getOriginalRGBA(), color));
        }

        mesh.unbind();
    }

    /**
     * Voxelized sprites draw per-voxel solid colors (u_useSolidColor) and
     * sample no texture, so no texture bind is needed — this just keeps the
     * sampler uniform pointing at unit 0.
     */
    private void bindColorPaletteTexture(ItemType itemType) {
        shaderProgram.setUniform("texture_sampler", 0);
    }

    /**
     * Creates the transformation matrix for sprite rendering (adjustable scale, adjustable XYZ rotation, adjustable positioning).
     */
    private Matrix4f createSpriteTransform() {
        Matrix4f transform = new Matrix4f();

        // Apply translation to position in hand (base + adjustment)
        Vector3f finalTranslation = new Vector3f(BASE_TRANSLATION).add(translationAdjustment);
        transform.translate(finalTranslation);

        // Apply scale (base * adjustment)
        float finalScale = BASE_SCALE * scaleAdjustment;
        transform.scale(finalScale);

        // Apply rotations around X, Y, Z axes (base + adjustment)
        Vector3f finalRotation = new Vector3f(BASE_ROTATION).add(rotationAdjustment);

        // Apply rotations in XYZ order (Tait-Bryan angles)
        transform.rotateX((float) Math.toRadians(finalRotation.x));
        transform.rotateY((float) Math.toRadians(finalRotation.y));
        transform.rotateZ((float) Math.toRadians(finalRotation.z));

        return transform;
    }

    /**
     * The model transform {@link #renderVoxelizedSprite(ItemType, String)} draws under with this instance's
     * current adjustments (a fresh matrix), for callers that place the same sprite another way (an item's
     * generated mesh drawn where its voxels would be).
     */
    public Matrix4f currentSpriteTransform() {
        return createSpriteTransform();
    }

    /**
     * Builds the base sprite model transform — identical to
     * {@link #createSpriteTransform()} with zero instance adjustments. Exposed so
     * other systems (e.g. the fishing line) can locate a held item's geometry in
     * the same eye space the sprite is rendered in.
     */
    public static Matrix4f getBaseSpriteTransform() {
        Matrix4f transform = new Matrix4f();
        transform.translate(BASE_TRANSLATION);
        transform.scale(BASE_SCALE);
        transform.rotateX((float) Math.toRadians(BASE_ROTATION.x));
        transform.rotateY((float) Math.toRadians(BASE_ROTATION.y));
        transform.rotateZ((float) Math.toRadians(BASE_ROTATION.z));
        return transform;
    }

    /**
     * Gets the current model matrix from the shader.
     */
    private Matrix4f getCurrentModelMatrix() {
        // Create identity matrix as placeholder - in real implementation,
        // you'd get this from the shader's current model matrix uniform
        return new Matrix4f();
    }

    /**
     * Applies a transformation matrix to the shader.
     */
    private void applyTransformMatrix(Matrix4f transform) {
        // Apply the transformation matrix to the model matrix uniform
        // Use the standard modelMatrix uniform name
        shaderProgram.setUniform("modelMatrix", transform);
    }

    /**
     * Restores OpenGL state after rendering.
     */
    private void restoreRenderState() {
        // Restore shader uniforms to standard values for other renderers
        shaderProgram.setUniform("u_useSolidColor", false);  // Critical: restore texture mode
        shaderProgram.setUniform("u_isUIElement", false);
        shaderProgram.setUniform("u_transformUVsForItem", false);

        // Restore standard white color (no tint)
        shaderProgram.setUniform("u_color", new Vector4f(1.0f, 1.0f, 1.0f, 1.0f));

        // Restore face culling state to what it was before (Main.java sets it to disabled by default)
        if (previousCullFaceEnabled) {
            GL11.glEnable(GL11.GL_CULL_FACE);
        } else {
            GL11.glDisable(GL11.GL_CULL_FACE);
        }

        // Keep blending enabled for UI elements
        // Keep depth testing enabled
    }

    /**
     * Preloads voxel data and meshes for all supported items.
     * Useful for reducing hitches during gameplay.
     */
    public void preloadAllVoxelMeshes() {
        logger.debug("Preloading voxel meshes...");

        for (ItemType itemType : ItemType.values()) {
            if (SpriteVoxelizer.isVoxelizable(itemType)) {
                getOrCreateMesh(SpriteVoxelizer.SpriteKey.of(itemType));
            }
        }

        logger.debug("Preloaded {} voxel meshes", meshCache.size());
    }

    /**
     * Gets statistics about the voxel renderer for debugging.
     */
    public String getStatistics() {
        int totalVoxels = 0;
        int totalIndices = 0;
        int totalColors = 0;

        for (Map.Entry<SpriteVoxelizer.SpriteKey, SpriteVoxelizer.VoxelizationResult> entry : voxelizationCache.entrySet()) {
            SpriteVoxelizer.VoxelizationResult result = entry.getValue();
            totalVoxels += result.getVoxels().size();
            if (result.getColorPalette() != null) {
                totalColors += result.getColorPalette().getColorCount();
            }
        }

        for (Map.Entry<SpriteVoxelizer.SpriteKey, VoxelMesh> entry : meshCache.entrySet()) {
            if (entry.getValue().isCreated()) {
                totalIndices += entry.getValue().getIndexCount();
            }
        }

        return String.format("VoxelizedSpriteRenderer: %d items cached, %d total voxels, %d total colors, %d total indices",
            meshCache.size(), totalVoxels, totalColors, totalIndices);
    }

    /**
     * Checks if an item type has a cached mesh.
     */
    public boolean hasCachedMesh(ItemType itemType) {
        return hasCachedMesh(itemType, null);
    }

    public boolean hasCachedMesh(ItemType itemType, String state) {
        SpriteVoxelizer.SpriteKey key = SpriteVoxelizer.SpriteKey.of(itemType, state);
        return meshCache.containsKey(key) && meshCache.get(key).isCreated();
    }

    /**
     * Clears all cached meshes, palettes, and voxel data.
     * Useful for resource management or when switching render modes.
     */
    public void clearCache() {
        // Clean up OpenGL resources
        for (VoxelMesh mesh : meshCache.values()) {
            mesh.cleanup();
        }

        // Clean up color palette textures
        for (SpriteVoxelizer.VoxelizationResult result : voxelizationCache.values()) {
            if (result.getColorPalette() != null) {
                result.getColorPalette().cleanup();
            }
        }

        meshCache.clear();
        voxelizationCache.clear();
        cookBlends.clear();
        SpriteVoxelizer.clearCache();

        logger.debug("Cleared voxel renderer cache");
    }

    /**
     * Tests the voxelized rendering system by preloading and reporting on all items.
     * This can be called during game initialization to verify everything works.
     */
    public void testVoxelizedRendering() {
        System.out.println("=== Voxelized Sprite Renderer Test ===");

        // Test sprite voxelization first
        SpriteVoxelizer.testVoxelization();

        // Preload all meshes and report results
        preloadAllVoxelMeshes();

        // Print final statistics
        System.out.println(getStatistics());

        System.out.println("=== Voxelized Renderer Test Complete ===");
    }

    /**
     * Adjusts the translation offset for voxel positioning (instance method).
     *
     * @param x X-axis adjustment
     * @param y Y-axis adjustment
     * @param z Z-axis adjustment
     */
    public void adjustInstanceTranslation(float x, float y, float z) {
        translationAdjustment.set(x, y, z);
    }

    /**
     * Adjusts the translation offset for voxel positioning (static method for backward compatibility).
     *
     * @param x X-axis adjustment
     * @param y Y-axis adjustment
     * @param z Z-axis adjustment
     */
    public static void adjustTranslation(float x, float y, float z) {
        if (defaultInstance != null) {
            defaultInstance.adjustInstanceTranslation(x, y, z);
        }
    }

    /**
     * Adjusts translation, rotation, and scale for voxel positioning (instance method).
     *
     * @param x X-axis translation adjustment
     * @param y Y-axis translation adjustment
     * @param z Z-axis translation adjustment
     * @param rotX X-axis rotation adjustment in degrees
     * @param rotY Y-axis rotation adjustment in degrees
     * @param rotZ Z-axis rotation adjustment in degrees
     * @param scale Scale multiplier (1.0 = base scale, 0.5 = half size, 2.0 = double size)
     */
    public void adjustInstanceTransform(float x, float y, float z, float rotX, float rotY, float rotZ, float scale) {
        translationAdjustment.set(x, y, z);
        rotationAdjustment.set(rotX, rotY, rotZ);
        scaleAdjustment = scale;
    }

    /**
     * Adjusts translation, rotation, and scale for voxel positioning (static method for backward compatibility).
     *
     * @param x X-axis translation adjustment
     * @param y Y-axis translation adjustment
     * @param z Z-axis translation adjustment
     * @param rotX X-axis rotation adjustment in degrees
     * @param rotY Y-axis rotation adjustment in degrees
     * @param rotZ Z-axis rotation adjustment in degrees
     * @param scale Scale multiplier (1.0 = base scale, 0.5 = half size, 2.0 = double size)
     */
    public static void adjustTransform(float x, float y, float z, float rotX, float rotY, float rotZ, float scale) {
        if (defaultInstance != null) {
            defaultInstance.adjustInstanceTransform(x, y, z, rotX, rotY, rotZ, scale);
        }
    }

    /**
     * Adjusts both translation and rotation for voxel positioning (no scale change) - instance method.
     *
     * @param x X-axis translation adjustment
     * @param y Y-axis translation adjustment
     * @param z Z-axis translation adjustment
     * @param rotX X-axis rotation adjustment in degrees
     * @param rotY Y-axis rotation adjustment in degrees
     * @param rotZ Z-axis rotation adjustment in degrees
     */
    public void adjustInstanceTransformNoScale(float x, float y, float z, float rotX, float rotY, float rotZ) {
        translationAdjustment.set(x, y, z);
        rotationAdjustment.set(rotX, rotY, rotZ);
    }

    /**
     * Adjusts both translation and rotation for voxel positioning (no scale change) - static method for backward compatibility.
     *
     * @param x X-axis translation adjustment
     * @param y Y-axis translation adjustment
     * @param z Z-axis translation adjustment
     * @param rotX X-axis rotation adjustment in degrees
     * @param rotY Y-axis rotation adjustment in degrees
     * @param rotZ Z-axis rotation adjustment in degrees
     */
    public static void adjustTransformNoScale(float x, float y, float z, float rotX, float rotY, float rotZ) {
        if (defaultInstance != null) {
            defaultInstance.adjustInstanceTransformNoScale(x, y, z, rotX, rotY, rotZ);
        }
    }

    /**
     * Adjusts both translation and single-axis rotation for voxel positioning (instance method).
     *
     * @param x X-axis translation adjustment
     * @param y Y-axis translation adjustment
     * @param z Z-axis translation adjustment
     * @param rotation Single rotation adjustment applied to Y-axis in degrees
     */
    public void adjustInstanceTransformSingleRotation(float x, float y, float z, float rotation) {
        translationAdjustment.set(x, y, z);
        rotationAdjustment.set(0.0f, rotation, 0.0f);
    }

    /**
     * Adjusts both translation and single-axis rotation for voxel positioning (static method for backward compatibility).
     *
     * @param x X-axis translation adjustment
     * @param y Y-axis translation adjustment
     * @param z Z-axis translation adjustment
     * @param rotation Single rotation adjustment applied to Y-axis in degrees
     */
    public static void adjustTransformSingleRotation(float x, float y, float z, float rotation) {
        if (defaultInstance != null) {
            defaultInstance.adjustInstanceTransformSingleRotation(x, y, z, rotation);
        }
    }

    /**
     * Gets the current translation adjustment values (instance method).
     *
     * @return Copy of the current translation adjustment
     */
    public Vector3f getInstanceTranslationAdjustment() {
        return new Vector3f(translationAdjustment);
    }

    /**
     * Gets the current translation adjustment values (static method for backward compatibility).
     *
     * @return Copy of the current translation adjustment
     */
    public static Vector3f getTranslationAdjustment() {
        if (defaultInstance != null) {
            return defaultInstance.getInstanceTranslationAdjustment();
        }
        return new Vector3f(0.0f, 0.0f, 0.0f);
    }

    /**
     * Gets the base translation values.
     *
     * @return Copy of the base translation
     */
    public static Vector3f getBaseTranslation() {
        return new Vector3f(BASE_TRANSLATION);
    }

    /**
     * Gets the final translation (base + adjustment) - instance method.
     *
     * @return Copy of the final translation
     */
    public Vector3f getInstanceFinalTranslation() {
        return new Vector3f(BASE_TRANSLATION).add(translationAdjustment);
    }

    /**
     * Gets the final translation (base + adjustment) - static method for backward compatibility.
     *
     * @return Copy of the final translation
     */
    public static Vector3f getFinalTranslation() {
        if (defaultInstance != null) {
            return defaultInstance.getInstanceFinalTranslation();
        }
        return new Vector3f(BASE_TRANSLATION);
    }

    /**
     * Gets the current rotation adjustment values (instance method).
     *
     * @return Copy of current rotation adjustment (X, Y, Z degrees)
     */
    public Vector3f getInstanceRotationAdjustment() {
        return new Vector3f(rotationAdjustment);
    }

    /**
     * Gets the current rotation adjustment values (static method for backward compatibility).
     *
     * @return Copy of current rotation adjustment (X, Y, Z degrees)
     */
    public static Vector3f getRotationAdjustment() {
        if (defaultInstance != null) {
            return defaultInstance.getInstanceRotationAdjustment();
        }
        return new Vector3f(0.0f, 0.0f, 0.0f);
    }

    /**
     * Gets the base rotation angles.
     *
     * @return Copy of base rotation (X, Y, Z degrees)
     */
    public static Vector3f getBaseRotation() {
        return new Vector3f(BASE_ROTATION);
    }

    /**
     * Gets the final rotation angles (base + adjustment) - instance method.
     *
     * @return Copy of final rotation (X, Y, Z degrees)
     */
    public Vector3f getInstanceFinalRotation() {
        return new Vector3f(BASE_ROTATION).add(rotationAdjustment);
    }

    /**
     * Gets the final rotation angles (base + adjustment) - static method for backward compatibility.
     *
     * @return Copy of final rotation (X, Y, Z degrees)
     */
    public static Vector3f getFinalRotation() {
        if (defaultInstance != null) {
            return defaultInstance.getInstanceFinalRotation();
        }
        return new Vector3f(BASE_ROTATION);
    }

    /**
     * Gets the current scale adjustment value (instance method).
     *
     * @return Current scale multiplier
     */
    public float getInstanceScaleAdjustment() {
        return scaleAdjustment;
    }

    /**
     * Gets the current scale adjustment value (static method for backward compatibility).
     *
     * @return Current scale multiplier
     */
    public static float getScaleAdjustment() {
        if (defaultInstance != null) {
            return defaultInstance.getInstanceScaleAdjustment();
        }
        return 1.0f;
    }

    /**
     * Gets the base scale value.
     *
     * @return Base scale multiplier
     */
    public static float getBaseScale() {
        return BASE_SCALE;
    }

    /**
     * Gets the final scale (base * adjustment) - instance method.
     *
     * @return Final scale multiplier
     */
    public float getInstanceFinalScale() {
        return BASE_SCALE * scaleAdjustment;
    }

    /**
     * Gets the final scale (base * adjustment) - static method for backward compatibility.
     *
     * @return Final scale multiplier
     */
    public static float getFinalScale() {
        if (defaultInstance != null) {
            return defaultInstance.getInstanceFinalScale();
        }
        return BASE_SCALE;
    }

    /**
     * Cleans up all OpenGL resources.
     */
    public void cleanup() {
        clearCache();
    }
}