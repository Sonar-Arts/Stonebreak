package com.stonebreak.rendering.models.entities;

import com.openmason.engine.rendering.RenderOrigin;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.Entity;
import com.openmason.engine.rendering.blockdisplay.BlockDisplayMeshes;
import com.openmason.engine.rendering.blockdisplay.DisplayMesh;
import com.stonebreak.rendering.player.items.voxelization.VoxelizedSpriteRenderer;
import com.stonebreak.rendering.player.items.voxelization.SpriteVoxelizer;
import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.stonebreak.rendering.textures.BlockTextureArray;
import com.stonebreak.rendering.sbo.SBOHandMeshRegistry;
import com.stonebreak.rendering.player.items.ItemMeshes;
import com.stonebreak.world.World;
import org.joml.Matrix4f;
import org.joml.Vector2f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.List;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL20.*;
import com.stonebreak.rendering.gameWorld.UnderwaterFog;

/**
 * Specialized renderer for block and item drops in the world.
 * Block drops (and held blocks) draw as texture-array cubes or their SBO display mesh, lit like placed blocks
 * ({@link #beginLitBlock}); item drops as voxelized sprites.
 *
 * <p>Sprite items with a generated mesh (SBO 1.13, {@link ItemMeshes}) draw that mesh instead - held (third and
 * first person, remote players, decoys), on mob sockets (and arrows in flight), and as drops - through the lit
 * entity path ({@link EntityRenderer#renderItemMesh}) under exactly the matrix their voxels would use. Items
 * without one, cooking blends and hanging food stay voxelized sprites.
 */
public class DropRenderer {

    private static final Matrix4f IDENTITY = new Matrix4f();

    /** Lift of a voxelized item drop above its entity position (the sprite mesh is built raised for the hand). */
    private static final float VOXEL_DROP_LIFT = 1.3f;

    private final BlockTextureArray blockTextureArray;
    private final SBOHandMeshRegistry sboHandMeshRegistry;
    private final BlockDisplayMeshes displayMeshes;
    private final VoxelizedSpriteRenderer voxelizedSpriteRenderer;

    /** Per-block-type cube meshes for drops, textured from the block texture array. */
    private final java.util.Map<BlockType, DisplayMesh> dropCubeMeshes = new java.util.HashMap<>();

    private boolean initialized = false;
    
    // Reusable matrices to avoid allocations
    private final Matrix4f dropModelMatrix = new Matrix4f();
    private final Matrix4f rotationMatrix = new Matrix4f();
    
    /**
     * Creates a DropRenderer with the required dependencies.
     */
    public DropRenderer(BlockDisplayMeshes displayMeshes, BlockTextureArray blockTextureArray,
                        SBOHandMeshRegistry sboHandMeshRegistry, ShaderProgram shaderProgram) {
        this.blockTextureArray = blockTextureArray;
        this.sboHandMeshRegistry = sboHandMeshRegistry;
        this.displayMeshes = displayMeshes;
        this.voxelizedSpriteRenderer = new VoxelizedSpriteRenderer(shaderProgram);
        initialize();
    }
    
    /**
     * Initialize the drop renderer by creating necessary resources.
     */
    private void initialize() {
        if (initialized) return;

        // Preload voxel meshes for all supported items to reduce hitches during gameplay
        voxelizedSpriteRenderer.preloadAllVoxelMeshes();
        initialized = true;
    }
    
    /**
     * Renders opaque block/item drops. Call this BEFORE the transparent water pass
     * so that drops write depth values and can be occluded by water.
     */
    public void renderOpaqueDrops(List<Entity> drops, ShaderProgram shaderProgram, Matrix4f projectionMatrix, Matrix4f viewMatrix,
                                  World world, org.joml.Vector3dc cameraPos) {
        if (drops == null || drops.isEmpty()) return;

        shaderProgram.bind();
        shaderProgram.setUniform("projectionMatrix", projectionMatrix);
        shaderProgram.setUniform("u_renderPass", 0);
        shaderProgram.setUniform("texture_sampler", 0);
        shaderProgram.setUniform("u_isText", false);

        // Underwater fog
        float fogDensity = 0.0f;
        Vector3f fogColor = new Vector3f(0.1f, 0.3f, 0.5f);
        if (world != null && cameraPos != null) {
            int camX = (int) Math.floor(cameraPos.x());
            int camY = (int) Math.floor(cameraPos.y());
            int camZ = (int) Math.floor(cameraPos.z());
            // Depth-scaled, so a drop dissolves at the same range as the
            // seabed behind it (see UnderwaterFog).
            if (world.isPositionUnderwater(camX, camY, camZ)) {
                fogDensity = UnderwaterFog.density((float) cameraPos.y());
            }
        }
        // Render space: the fragment stage differences it against fragPos.
        shaderProgram.setUniform("u_cameraPos", cameraPos != null
                ? RenderOrigin.toRender(cameraPos, new Vector3f()) : new Vector3f(0, 0, 0));
        shaderProgram.setUniform("u_underwaterFogDensity", fogDensity);
        shaderProgram.setUniform("u_underwaterFogColor", fogColor);

        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        blockTextureArray.bind();
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        glEnable(GL_DEPTH_TEST);
        glDepthMask(true);  // Write depth so water can occlude drops

        for (Entity drop : drops) {
            if (!drop.isAlive()) continue;

            // Opaque block drops + all item drops go in this pass
            if (drop instanceof com.stonebreak.mobs.entities.BlockDrop bd) {
                BlockType bt = bd.getBlockType();
                if (bt != null && isTransparentBlock(bt)) continue; // skip transparent, handled by renderTransparentDrops
                glDisable(GL_BLEND);
                renderDrop(drop, shaderProgram, viewMatrix, projectionMatrix, world, cameraPos);
            } else if (drop instanceof com.stonebreak.mobs.entities.ItemDrop) {
                // Item drops: voxelized uses u_useSolidColor (ignores render pass), fallback uses u_isUIElement;
                // meshed items draw through the entity shader and re-bind this one.
                BlockType stackBlock = getBlockTypeFromDrop(drop);
                if (stackBlock != BlockType.AIR && isTransparentBlock(stackBlock)) {
                    continue; // transparent block stack, handled by renderTransparentDrops
                }
                glDisable(GL_BLEND);
                renderDrop(drop, shaderProgram, viewMatrix, projectionMatrix, world, cameraPos);
            }
        }

        // Restore view matrix (renderDrop overwrites it with view*model per drop)
        shaderProgram.setUniform("viewMatrix", viewMatrix);

        // Restore state
        glDepthMask(true);
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        GL30.glBindVertexArray(0);
        shaderProgram.setUniform("u_transformUVsForItem", false);
        shaderProgram.setUniform("u_isUIElement", false);
        shaderProgram.setBool("u_groundFogAtPoint", false);
        shaderProgram.setUniform("u_useSolidColor", false);
        shaderProgram.setUniform("u_color", new Vector4f(1.0f, 1.0f, 1.0f, 1.0f));
    }

    /**
     * Renders transparent block drops. Call this AFTER the transparent water pass.
     */
    public void renderTransparentDrops(List<Entity> drops, ShaderProgram shaderProgram, Matrix4f projectionMatrix, Matrix4f viewMatrix,
                                       World world, org.joml.Vector3dc cameraPos) {
        if (drops == null || drops.isEmpty()) return;

        shaderProgram.bind();
        shaderProgram.setUniform("projectionMatrix", projectionMatrix);
        shaderProgram.setUniform("u_renderPass", 0);
        shaderProgram.setUniform("texture_sampler", 0);
        shaderProgram.setUniform("u_isText", false);

        // Underwater fog
        float fogDensity = 0.0f;
        Vector3f fogColor = new Vector3f(0.1f, 0.3f, 0.5f);
        if (world != null && cameraPos != null) {
            int camX = (int) Math.floor(cameraPos.x());
            int camY = (int) Math.floor(cameraPos.y());
            int camZ = (int) Math.floor(cameraPos.z());
            // Depth-scaled, so a drop dissolves at the same range as the
            // seabed behind it (see UnderwaterFog).
            if (world.isPositionUnderwater(camX, camY, camZ)) {
                fogDensity = UnderwaterFog.density((float) cameraPos.y());
            }
        }
        // Render space: the fragment stage differences it against fragPos.
        shaderProgram.setUniform("u_cameraPos", cameraPos != null
                ? RenderOrigin.toRender(cameraPos, new Vector3f()) : new Vector3f(0, 0, 0));
        shaderProgram.setUniform("u_underwaterFogDensity", fogDensity);
        shaderProgram.setUniform("u_underwaterFogColor", fogColor);

        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        blockTextureArray.bind();
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        glEnable(GL_DEPTH_TEST);
        glDepthMask(false);
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);

        for (Entity drop : drops) {
            if (!drop.isAlive()) continue;
            if (drop instanceof com.stonebreak.mobs.entities.BlockDrop bd) {
                BlockType bt = bd.getBlockType();
                if (bt == null || !isTransparentBlock(bt)) continue; // only transparent blocks
                renderDrop(drop, shaderProgram, viewMatrix, projectionMatrix, world, cameraPos);
            } else if (drop instanceof com.stonebreak.mobs.entities.ItemDrop) {
                // Item drops carrying a transparent block stack render here too.
                BlockType stackBlock = getBlockTypeFromDrop(drop);
                if (stackBlock == BlockType.AIR || !isTransparentBlock(stackBlock)) continue; // only transparent block stacks
                renderDrop(drop, shaderProgram, viewMatrix, projectionMatrix, world, cameraPos);
            }
        }

        // Restore view matrix (renderDrop overwrites it with view*model per drop)
        shaderProgram.setUniform("viewMatrix", viewMatrix);

        // Restore state
        glDepthMask(true);
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        GL30.glBindVertexArray(0);
        shaderProgram.setUniform("u_transformUVsForItem", false);
        shaderProgram.setUniform("u_isUIElement", false);
        shaderProgram.setBool("u_groundFogAtPoint", false);
        shaderProgram.setUniform("u_useSolidColor", false);
        shaderProgram.setUniform("u_color", new Vector4f(1.0f, 1.0f, 1.0f, 1.0f));
    }

    /**
     * Renders all drops in the world. This method should be called before UI rendering
     * to ensure drops render underneath the UI.
     *
     * @deprecated Use {@link #renderOpaqueDrops} and {@link #renderTransparentDrops} instead
     * to ensure proper depth-buffer interaction with water rendering.
     */
    @Deprecated
    public void renderDrops(List<Entity> drops, ShaderProgram shaderProgram, Matrix4f projectionMatrix, Matrix4f viewMatrix) {
        renderDrops(drops, shaderProgram, projectionMatrix, viewMatrix, null, null);
    }

    /**
     * Renders all drops in the world with underwater fog support.
     * @param drops List of drop entities to render
     * @param shaderProgram Shader program to use
     * @param projectionMatrix Projection matrix
     * @param viewMatrix View matrix
     * @param world World instance for underwater detection (can be null)
     * @param cameraPos Camera position for fog distance calculation (can be null)
     */
    public void renderDrops(List<Entity> drops, ShaderProgram shaderProgram, Matrix4f projectionMatrix, Matrix4f viewMatrix,
                           World world, org.joml.Vector3dc cameraPos) {
        if (drops == null || drops.isEmpty()) {
            return;
        }

        // Ensure shader is bound
        shaderProgram.bind();

        // Set common uniforms
        shaderProgram.setUniform("projectionMatrix", projectionMatrix);
        shaderProgram.setUniform("texture_sampler", 0);
        // Off by default; block-drop draws switch to the texture array themselves.
        shaderProgram.setUniform("u_useTextureArray", false);
        shaderProgram.setUniform("u_isText", false);

        // Calculate underwater fog parameters once for all drops
        float fogDensity = 0.0f;
        Vector3f fogColor = new Vector3f(0.1f, 0.3f, 0.5f); // Blue-cyan water color

        if (world != null && cameraPos != null) {
            int camX = (int) Math.floor(cameraPos.x());
            int camY = (int) Math.floor(cameraPos.y());
            int camZ = (int) Math.floor(cameraPos.z());
            boolean cameraUnderwater = world.isPositionUnderwater(camX, camY, camZ);

            // Apply fog if camera is underwater (affects all drops)
            if (cameraUnderwater) {
                // Depth-scaled, matching the terrain/water fog (UnderwaterFog).
                fogDensity = UnderwaterFog.density((float) cameraPos.y());
            }
        }

        // Set underwater fog uniforms (applied to all drops)
        // Render space: the fragment stage differences it against fragPos.
        shaderProgram.setUniform("u_cameraPos", cameraPos != null
                ? RenderOrigin.toRender(cameraPos, new Vector3f()) : new Vector3f(0, 0, 0));
        shaderProgram.setUniform("u_underwaterFogDensity", fogDensity);
        shaderProgram.setUniform("u_underwaterFogColor", fogColor);

        // Bind the block texture array on unit 1 for block-drop cubes.
        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        blockTextureArray.bind();
        GL13.glActiveTexture(GL13.GL_TEXTURE0);

        // Enable depth testing for proper rendering
        glEnable(GL_DEPTH_TEST);

        // Note: Blending will be handled per-drop based on transparency requirements

        // Render each drop
        for (Entity drop : drops) {
            if (drop.isAlive() && isDropEntity(drop)) {
                renderDrop(drop, shaderProgram, viewMatrix, projectionMatrix, world, cameraPos);
            }
        }

        // Clean up state - restore blending for UI elements
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        GL30.glBindVertexArray(0);
        shaderProgram.setUniform("u_transformUVsForItem", false);

        // Reset UI element mode back to false for world rendering
        shaderProgram.setUniform("u_isUIElement", false);
        shaderProgram.setBool("u_groundFogAtPoint", false);
    }
    
    /**
     * One held object to draw this frame (#458): what it is, its SBO state (null = default) and its canonical held
     * frame in render space ({@link HeldItemFrames}: the grip on the posed body's grip socket).
     */
    public record HeldDraw(com.stonebreak.items.Item item, String state, Matrix4f frame) {}

    /**
     * Draws the held objects of player-shaped bodies (the local player in third person, other players, decoys) on
     * their grip sockets (#458). Dispatches on the object: blocks as their hand mesh (SBO display mesh, else a
     * textured cube; a unit cube on the frame's origin), item models as their model, sprite items with a generated
     * mesh as that lit mesh, everything else as its voxelized sprite (both under {@link HeldItemFrames#SPRITE}) -
     * the canonical held frames the grips are authored against. Also the first-person held object (the caller
     * passes the first-person lens as {@code projectionMatrix}).
     */
    public void renderHeldItems(java.util.List<HeldDraw> draws, ShaderProgram shaderProgram,
                                Matrix4f projectionMatrix, Matrix4f viewMatrix, org.joml.Vector3dc cameraPos) {
        if (draws == null || draws.isEmpty() || displayMeshes == null) return;

        shaderProgram.bind();
        shaderProgram.setUniform("projectionMatrix", projectionMatrix);
        shaderProgram.setUniform("u_renderPass", 0);
        shaderProgram.setUniform("texture_sampler", 0);
        shaderProgram.setUniform("u_useTextureArray", false); // block draws opt in per mesh
        shaderProgram.setUniform("u_isText", false);
        // Render space: the fragment stage differences it against fragPos.
        shaderProgram.setUniform("u_cameraPos", cameraPos != null
                ? RenderOrigin.toRender(cameraPos, new Vector3f()) : new Vector3f(0, 0, 0));
        shaderProgram.setUniform("u_underwaterFogDensity", 0.0f);
        shaderProgram.setUniform("u_underwaterFogColor", new Vector3f(0.1f, 0.3f, 0.5f));

        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        blockTextureArray.bind();
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        glEnable(GL_DEPTH_TEST);

        Matrix4f modelView = new Matrix4f();
        for (HeldDraw draw : draws) {
            com.stonebreak.items.Item held = draw.item();
            Matrix4f frame = draw.frame();
            if (held instanceof BlockType blockType && blockType != BlockType.AIR) {
                DisplayMesh sboMesh = sboHandMeshRegistry != null
                        ? sboHandMeshRegistry.getMesh(blockType)
                        : null;
                boolean isFlower = sboMesh != null && sboHandMeshRegistry.isCutoutMesh(blockType);
                beginLitBlock(shaderProgram, frame, viewMatrix,
                        RenderOrigin.toWorld(frame.getTranslation(new Vector3f()), new org.joml.Vector3d()));

                DisplayMesh mesh = sboMesh != null ? sboMesh : getDropCubeMesh(blockType);
                boolean isTransparent = isTransparentBlock(blockType);
                if (isFlower || isTransparent) {
                    glEnable(GL_BLEND);
                    glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
                } else {
                    glDisable(GL_BLEND);
                }
                glDepthMask(!isTransparent);
                shaderProgram.setUniform("u_useSolidColor", false);
                shaderProgram.setUniform("u_transformUVsForItem", false);
                shaderProgram.setUniform("u_useTextureArray", true);
                // Flower cross meshes have no per-vertex alpha flag — force alpha test.
                shaderProgram.setUniform("u_forceAlphaTest", isFlower);
                float alpha = isTransparent ? 0.95f : 1.0f;
                shaderProgram.setUniform("u_color", new Vector4f(1.0f, 1.0f, 1.0f, alpha));

                mesh.bind();
                glDrawElements(GL_TRIANGLES, mesh.getIndexCount(), GL_UNSIGNED_INT, 0);
                mesh.unbind();
                shaderProgram.setUniform("u_forceAlphaTest", false);
                endLitBlock(shaderProgram);
                glDepthMask(true);
            } else if (com.stonebreak.items.ItemModels.of(held) != null) {
                com.stonebreak.items.ItemModels.ItemModel model = com.stonebreak.items.ItemModels.of(held);
                EntityRenderer entityRenderer = entityRenderer();
                if (entityRenderer != null) {
                    entityRenderer.renderItemModel(model,
                            new Matrix4f(frame).mul(model.handTransform(new Matrix4f())), viewMatrix,
                            projectionMatrix, false);
                    shaderProgram.bind();
                }
            } else if (held instanceof ItemType itemType && SpriteVoxelizer.isVoxelizable(itemType)) {
                if (drawItemMesh(itemType, draw.state(), new Matrix4f(frame).mul(HeldItemFrames.SPRITE),
                        shaderProgram, viewMatrix, projectionMatrix, cameraPos)) {
                    continue;
                }
                shaderProgram.setUniform("viewMatrix", modelView.set(viewMatrix).mul(frame));
                groundFogAt(shaderProgram, frame);
                glDisable(GL_BLEND);
                glDepthMask(true);
                voxelizedSpriteRenderer.renderVoxelizedSprite(itemType, draw.state(),
                        new Matrix4f(HeldItemFrames.SPRITE));
            }
        }

        // Restore shared shader state — the loop overwrites viewMatrix per draw and tweaks
        // u_color/u_useTextureArray/u_useSolidColor/u_isUIElement/depthMask. The subsequent
        // chunk transparent pass relies on viewMatrix being the camera view AND
        // u_useTextureArray=true (it does not re-bind either). If we leave the per-hand
        // model-view, water/ice/glass renders transformed by it. If we leave u_useTextureArray
        // false (the function sets it false at entry and only re-sets to true INSIDE the loop
        // body, so a run with no held items leaks the entry-time false), the chunk shader
        // samples the wrong texture and water renders black — visible as a flicker that
        // correlates with what remote players are holding.
        shaderProgram.setUniform("viewMatrix", viewMatrix);
        glDepthMask(true);
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        GL30.glBindVertexArray(0);
        shaderProgram.setUniform("u_transformUVsForItem", false);
        shaderProgram.setUniform("u_isUIElement", false);
        shaderProgram.setBool("u_groundFogAtPoint", false);
        shaderProgram.setUniform("u_useSolidColor", false);
        shaderProgram.setUniform("u_useTextureArray", true);
        shaderProgram.setUniform("u_color", new Vector4f(1.0f, 1.0f, 1.0f, 1.0f));
    }

    /**
     * Switches the world shader to how placed blocks are lit, for one block drawn from its hand/display mesh (a held
     * or dropped block): world.frag's lit path (sun + sun and cloud shadows, sky light, torches, fog) instead of the
     * flat UI branch. {@code model} goes in modelMatrix (render space, so fragPos is too) and {@code view} is the
     * plain camera view. The display mesh has no normals or per-vertex light, so the face normal is derived in the
     * fragment stage and the sky light is probed once at {@code lightAt} (world coordinates), the same probe the lit
     * entities and item meshes use. Pair with {@link #endLitBlock}.
     */
    private static void beginLitBlock(ShaderProgram shaderProgram, Matrix4f model, Matrix4f view,
                                      org.joml.Vector3dc lightAt) {
        shaderProgram.setUniform("viewMatrix", view);
        shaderProgram.setUniform("modelMatrix", model);
        shaderProgram.setUniform("u_isUIElement", false);
        shaderProgram.setBool("u_groundFogAtPoint", false); // fragPos is real now: fogged per fragment
        shaderProgram.setUniform("u_derivedNormals", true);
        shaderProgram.setUniform("u_lightAt",
                SbeEntityRenderer.sampleEntityLight(com.stonebreak.core.Game.getWorld(), lightAt));
    }

    /** Undoes {@link #beginLitBlock}'s lit-block state (identity model, mesh normals, per-vertex light). */
    private static void endLitBlock(ShaderProgram shaderProgram) {
        shaderProgram.setUniform("u_derivedNormals", false);
        shaderProgram.setUniform("u_lightAt", -1.0f);
        shaderProgram.setUniform("modelMatrix", IDENTITY);
    }

    /** The entity renderer lit item draws go through (null before the renderer is up). */
    private static EntityRenderer entityRenderer() {
        com.stonebreak.rendering.Renderer renderer = com.stonebreak.core.Game.getRenderer();
        return renderer != null ? renderer.getEntityRenderer() : null;
    }

    /**
     * Draws {@code type}'s generated mesh for {@code state} ({@link ItemMeshes}) lit through the entity path,
     * {@code base} = the render-space model matrix its voxelized sprite would be drawn under (frame times sprite
     * transform), {@code viewMatrix} = the plain camera view. The entity draw restores the GL program, unit-0
     * texture, active unit and VAO it found; this re-binds the world shader wrapper on top, and every caller sets
     * its own per-draw uniforms (viewMatrix, blend, depth mask) before the next draw and restores the shared
     * state at the end of its loop as before.
     *
     * @return false when the item (in that state) has no mesh or nothing could draw it: draw the voxels instead
     */
    private boolean drawItemMesh(ItemType type, String state, Matrix4f base, ShaderProgram shaderProgram,
                                 Matrix4f viewMatrix, Matrix4f projectionMatrix, org.joml.Vector3dc cameraPos) {
        com.openmason.engine.entity.model.EntityAsset asset = ItemMeshes.get(type, state);
        if (asset == null) return false;
        EntityRenderer entityRenderer = entityRenderer();
        if (entityRenderer == null) return false;
        boolean drawn = entityRenderer.renderItemMesh(asset, base, viewMatrix, projectionMatrix, cameraPos, false);
        shaderProgram.bind();
        return drawn;
    }

    /**
     * Fogs the next draw by the Shade's ground fog at the model's origin (render space).
     * These draws fold their model into viewMatrix, so the shader's fragPos is
     * model-local and cannot place the fog itself; at a quarter block across, one
     * point per item is indistinguishable from per-pixel.
     */
    private static void groundFogAt(ShaderProgram shaderProgram, Matrix4f model) {
        shaderProgram.setBool("u_groundFogAtPoint", true);
        shaderProgram.setVec3("u_groundFogPoint", model.getTranslation(new Vector3f()));
    }

    /**
     * Renders a single drop entity.
     */
    private void renderDrop(Entity drop, ShaderProgram shaderProgram, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                            World world, org.joml.Vector3dc cameraPos) {
        // Create model matrix for the drop
        org.joml.Vector3d dropPos = drop.getPosition();
        float dropAge = drop.getAge();

        // Apply bobbing animation
        float bobOffset = (float) Math.sin(dropAge * 2.0f) * 0.1f;

        if (isItemDrop(drop)) {
            // For 3D voxelized items, create standard transformation with spinning rotation
            float rotationY = dropAge * 30.0f; // Slower rotation for voxelized items

            RenderOrigin.modelAt(dropModelMatrix, dropPos.x, dropPos.y + bobOffset, dropPos.z)
                .scale(0.25f); // Same size as blocks for consistency

            // Apply rotation for spinning effect
            rotationMatrix.identity().rotateY((float) Math.toRadians(rotationY));
            dropModelMatrix.mul(rotationMatrix);
        } else {
            // For block drops, keep spinning rotation
            float rotationY = dropAge * 50.0f; // Rotate 50 degrees per second

            RenderOrigin.modelAt(dropModelMatrix, dropPos.x, dropPos.y + bobOffset, dropPos.z)
                .scale(0.25f); // Make drops smaller than full blocks

            // Apply rotation for spinning effect
            rotationMatrix.identity().rotateY((float) Math.toRadians(rotationY));
            dropModelMatrix.mul(rotationMatrix);
        }

        // Combine with view matrix
        Matrix4f modelViewMatrix = new Matrix4f(viewMatrix).mul(dropModelMatrix);
        shaderProgram.setUniform("viewMatrix", modelViewMatrix);
        groundFogAt(shaderProgram, dropModelMatrix);

        // Render based on drop type
        if (isBlockDrop(drop)) {
            renderBlockDrop(drop, shaderProgram, viewMatrix);
        } else if (isItemDrop(drop)) {
            renderItemDrop(drop, shaderProgram, viewMatrix, projectionMatrix, cameraPos);
        }
    }
    
    /**
     * Renders a block drop as its SBO display mesh or a texture-array cube, lit like a placed block.
     * Depth mask and blending are controlled by the caller (renderOpaqueDrops/renderTransparentDrops).
     */
    private void renderBlockDrop(Entity drop, ShaderProgram shaderProgram, Matrix4f viewMatrix) {
        BlockType blockType = getBlockTypeFromDrop(drop);
        if (blockType == null || blockType == BlockType.AIR) {
            return;
        }
        if (displayMeshes == null) {
            return;
        }

        // Blocks with an SBO display mesh (flower crosses, the door panel)
        // render as their actual model geometry; other blocks as cubes.
        DisplayMesh sboMesh = sboHandMeshRegistry != null
                ? sboHandMeshRegistry.getMesh(blockType)
                : null;
        boolean isFlowerMesh = sboMesh != null && sboHandMeshRegistry.isCutoutMesh(blockType);
        DisplayMesh mesh = sboMesh != null ? sboMesh : getDropCubeMesh(blockType);

        // Note: blending and depth mask are now controlled by the caller
        // (renderOpaqueDrops sets glDepthMask(true)/blend OFF, renderTransparentDrops sets glDepthMask(false)/blend ON)

        // Lit like a placed block (and like the item meshes dropped beside it), not the flat UI branch.
        beginLitBlock(shaderProgram, dropModelMatrix, viewMatrix, drop.getPosition());
        shaderProgram.setUniform("u_useSolidColor", false);

        // Mesh carries tile-local UVs; layers select the array texture.
        shaderProgram.setUniform("u_transformUVsForItem", false);
        shaderProgram.setUniform("u_useTextureArray", true);
        // Flower cross meshes have no per-vertex alpha flag — force alpha test.
        shaderProgram.setUniform("u_forceAlphaTest", isFlowerMesh);

        // Set color - full opacity for opaque blocks, slight transparency for transparent blocks
        float alpha = isTransparentBlock(blockType) ? 0.95f : 1.0f;
        shaderProgram.setUniform("u_color", new Vector4f(1.0f, 1.0f, 1.0f, alpha));

        // Render the block mesh from the block texture array.
        mesh.bind();
        glDrawElements(GL_TRIANGLES, mesh.getIndexCount(), GL_UNSIGNED_INT, 0);
        mesh.unbind();

        shaderProgram.setUniform("u_forceAlphaTest", false);
        endLitBlock(shaderProgram);
        // Restore depth writes for subsequent rendering
        glDepthMask(true);
    }

    /**
     * Returns a cached cube mesh for the block type, textured from the block
     * texture array. Built lazily on first use.
     */
    private DisplayMesh getDropCubeMesh(BlockType blockType) {
        return dropCubeMeshes.computeIfAbsent(blockType, bt -> {
            // Display-cube face order: front(+Z), back(-Z), left(-X), right(+X), top(+Y), bottom(-Y)
            // mapped to MMS face ids: south(3), north(2), west(5), east(4), top(0), bottom(1).
            float[] faceLayers = {
                blockTextureArray.getBlockFaceLayer(bt, 3),
                blockTextureArray.getBlockFaceLayer(bt, 2),
                blockTextureArray.getBlockFaceLayer(bt, 5),
                blockTextureArray.getBlockFaceLayer(bt, 4),
                blockTextureArray.getBlockFaceLayer(bt, 0),
                blockTextureArray.getBlockFaceLayer(bt, 1)
            };
            return displayMeshes.createLayeredCube("drop_cube_" + bt.name(), faceLayers);
        });
    }
    
    /**
     * Renders an item drop as a 3D voxelized representation.
     */
    private void renderItemDrop(Entity drop, ShaderProgram shaderProgram, Matrix4f viewMatrix,
                                Matrix4f projectionMatrix, org.joml.Vector3dc cameraPos) {
        ItemType itemType = getItemTypeFromDrop(drop);
        if (itemType == null) {
            // ItemStack-backed drops of a block id render as blocks: asItemType() is
            // null for block stacks, and skipping here would leave them invisible.
            BlockType blockType = getBlockTypeFromDrop(drop);
            if (blockType != null && blockType != BlockType.AIR) {
                renderBlockDrop(drop, shaderProgram, viewMatrix);
            }
            return;
        }

        // Pull SBO state from the drop's stack so multi-state items (e.g. filled
        // wooden bucket) render the correct variant instead of the default.
        String state = null;
        if (drop instanceof com.stonebreak.mobs.entities.ItemDrop itemDrop) {
            com.stonebreak.items.ItemStack stack = itemDrop.getItemStack();
            if (stack != null) state = stack.getState();
        }

        // All items are SBO-backed: their generated mesh, lit (the real model matrix and the camera view, not the
        // view*model the world shader gets), else the voxelized sprite under the same transform.
        if (SpriteVoxelizer.isVoxelizable(itemType)) {
            Matrix4f spriteTransform = dropSpriteTransform();
            if (!drawItemMesh(itemType, state, new Matrix4f(dropModelMatrix).mul(spriteTransform), shaderProgram,
                    viewMatrix, projectionMatrix, cameraPos)) {
                voxelizedSpriteRenderer.renderVoxelizedSprite(itemType, state, spriteTransform);
            }
        }
    }

    /**
     * Draws the held items mobs carry on their sockets (a goblin's dagger or bow), queued by the
     * entity pass at each socket's posed matrix. In the socket frame the item is centred on the
     * origin, one unit across, lying in the XY plane with its long axis along +Y (see
     * {@link HeldItemFrames#SPRITE}); the socket's own transform does the rest of the fitting. Items with a generated
     * mesh draw it lit under the same matrix (arrows in flight too), except cooking blends and hanging food
     * ({@link SocketItemQueue.Entry#spriteOnly()}).
     */
    public void renderSocketItems(SocketItemQueue queue, ShaderProgram shaderProgram,
                                  Matrix4f projectionMatrix, Matrix4f viewMatrix, org.joml.Vector3dc cameraPos) {
        if (queue.entries().isEmpty()) return;

        shaderProgram.bind();
        shaderProgram.setUniform("projectionMatrix", projectionMatrix);
        shaderProgram.setUniform("u_renderPass", 0);
        shaderProgram.setUniform("texture_sampler", 0);
        shaderProgram.setUniform("u_isText", false);
        shaderProgram.setUniform("u_cameraPos", cameraPos != null
                ? RenderOrigin.toRender(cameraPos, new Vector3f()) : new Vector3f(0, 0, 0));
        shaderProgram.setUniform("u_underwaterFogDensity", 0.0f);
        shaderProgram.setUniform("u_underwaterFogColor", new Vector3f(0.1f, 0.3f, 0.5f));
        glEnable(GL_DEPTH_TEST);
        glDisable(GL_BLEND);
        glDepthMask(true);

        Matrix4f modelView = new Matrix4f();
        for (SocketItemQueue.Entry entry : queue.entries()) {
            if (!SpriteVoxelizer.isVoxelizable(entry.type())) continue;
            if (!entry.spriteOnly() && entry.cooksInto() == null
                    && drawItemMesh(entry.type(), entry.state(),
                            new Matrix4f(entry.socketMatrix()).mul(HeldItemFrames.SPRITE),
                            shaderProgram, viewMatrix, projectionMatrix, cameraPos)) {
                continue;
            }
            modelView.set(viewMatrix).mul(entry.socketMatrix());
            shaderProgram.setUniform("viewMatrix", modelView);
            groundFogAt(shaderProgram, entry.socketMatrix());
            if (entry.cooksInto() != null && SpriteVoxelizer.isVoxelizable(entry.cooksInto())) {
                voxelizedSpriteRenderer.renderCookingSprite(entry.type(), entry.cooksInto(), entry.cooked(),
                        new Matrix4f(HeldItemFrames.SPRITE));
            } else {
                voxelizedSpriteRenderer.renderVoxelizedSprite(entry.type(), entry.state(), new Matrix4f(HeldItemFrames.SPRITE));
            }
        }

        // Same shared-state restore as renderHeldItems: later passes assume the camera view.
        shaderProgram.setUniform("viewMatrix", viewMatrix);
        glDepthMask(true);
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        GL30.glBindVertexArray(0);
        shaderProgram.setUniform("u_transformUVsForItem", false);
        shaderProgram.setUniform("u_isUIElement", false);
        shaderProgram.setBool("u_groundFogAtPoint", false);
        shaderProgram.setUniform("u_useSolidColor", false);
        shaderProgram.setUniform("u_useTextureArray", true);
        shaderProgram.setUniform("u_color", new Vector4f(1.0f, 1.0f, 1.0f, 1.0f));
        queue.clear();
    }

    /**
     * The sprite transform of an item drop: the voxel renderer's in-hand transform lifted by
     * {@link #VOXEL_DROP_LIFT} (its base translation sinks the sprite for the hand), so drops float above the
     * ground. The adjustment is instance-local and restored at once, never touching held-item rendering.
     */
    private Matrix4f dropSpriteTransform() {
        Vector3f originalTranslation = voxelizedSpriteRenderer.getInstanceTranslationAdjustment();
        Vector3f originalRotation = voxelizedSpriteRenderer.getInstanceRotationAdjustment();
        float originalScale = voxelizedSpriteRenderer.getInstanceScaleAdjustment();
        voxelizedSpriteRenderer.adjustInstanceTransform(
            0.0f, VOXEL_DROP_LIFT, 0.0f,  // Translation: lift Y position
            0.0f, 0.0f, 0.0f,             // Rotation: no additional rotation needed
            1.0f                          // Scale: keep same scale
        );
        try {
            return voxelizedSpriteRenderer.currentSpriteTransform();
        } finally {
            voxelizedSpriteRenderer.adjustInstanceTransform(
                originalTranslation.x, originalTranslation.y, originalTranslation.z,
                originalRotation.x, originalRotation.y, originalRotation.z,
                originalScale
            );
        }
    }

    /**
     * Helper methods to determine drop entity types and extract data.
     * These would need to be implemented based on the actual drop entity structure.
     */
    
    private boolean isDropEntity(Entity entity) {
        return entity instanceof com.stonebreak.mobs.entities.BlockDrop || 
               entity instanceof com.stonebreak.mobs.entities.ItemDrop;
    }
    
    private boolean isBlockDrop(Entity drop) {
        return drop instanceof com.stonebreak.mobs.entities.BlockDrop;
    }
    
    private boolean isItemDrop(Entity drop) {
        return drop instanceof com.stonebreak.mobs.entities.ItemDrop;
    }
    
    private BlockType getBlockTypeFromDrop(Entity drop) {
        if (drop instanceof com.stonebreak.mobs.entities.BlockDrop blockDrop) {
            return blockDrop.getBlockType();
        }
        if (drop instanceof com.stonebreak.mobs.entities.ItemDrop itemDrop) {
            // ItemStack-backed drops of a block id (e.g. a block-typed stack) carry
            // their block type on the stack — asItemType() is null for them, so the
            // item path alone would silently skip rendering.
            com.stonebreak.items.ItemStack stack = itemDrop.getItemStack();
            BlockType blockType = stack != null ? stack.asBlockType() : null;
            if (blockType != null) {
                return blockType;
            }
        }
        return BlockType.AIR; // Default fallback
    }
    
    private ItemType getItemTypeFromDrop(Entity drop) {
        if (drop instanceof com.stonebreak.mobs.entities.ItemDrop itemDrop) {
            return itemDrop.getItemType();
        }
        return null; // No item type
    }
    
    /**
     * Determines if a block type should be considered transparent for rendering purposes.
     * Transparent blocks need special depth handling to render properly.
     * Uses the same logic as BlockType.isTransparent() to respect leaf transparency setting.
     */
    private boolean isTransparentBlock(BlockType blockType) {
        // Use the BlockType's isTransparent() method which handles leaf transparency setting
        return blockType.isTransparent();
    }
    
    /**
     * Gets statistics about the voxelized item drop rendering.
     */
    public String getVoxelizationStatistics() {
        return voxelizedSpriteRenderer.getStatistics();
    }

    /**
     * Checks if an item type uses voxelized rendering for drops.
     */
    public boolean usesVoxelizedRendering(ItemType itemType) {
        return SpriteVoxelizer.isVoxelizable(itemType);
    }

    /**
     * Tests the drop rendering system including voxelization.
     */
    public void testDropRendering() {
        System.out.println("=== Drop Renderer Test ===");

        // Test voxelization system
        voxelizedSpriteRenderer.testVoxelizedRendering();

        // Test positioning adjustments for voxelized items
        System.out.println("\nTesting voxelized item drop positioning:");
        System.out.println("  Base VoxelizedSpriteRenderer Y offset: " + VoxelizedSpriteRenderer.getBaseTranslation().y + "f");
        System.out.println("  Drop Y compensation offset: 1.3f");
        System.out.println("  Final effective Y offset for drops: " + (VoxelizedSpriteRenderer.getBaseTranslation().y + 1.3f) + "f");
        System.out.println("  Result: Item drops should float ~0.2f units above their base position");
        System.out.println("  Using instance-specific transforms to avoid interference with hand-held items");

        // Report which items use which rendering method
        System.out.println("\nItem Drop Rendering Methods:");
        for (ItemType itemType : ItemType.values()) {
            if (usesVoxelizedRendering(itemType)) {
                System.out.println("  " + itemType.getName() + ": 3D Voxelized (with positioning adjustment)");
            } else {
                System.out.println("  " + itemType.getName() + ": 2D Billboard Fallback");
            }
        }

        System.out.println("=== Drop Renderer Test Complete ===");
    }

    /**
     * Cleanup OpenGL resources.
     */
    public void cleanup() {
        if (voxelizedSpriteRenderer != null) {
            voxelizedSpriteRenderer.cleanup();
        }
    }
}