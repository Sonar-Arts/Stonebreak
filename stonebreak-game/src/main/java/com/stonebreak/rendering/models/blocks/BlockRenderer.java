package com.stonebreak.rendering.models.blocks;

import com.openmason.engine.rendering.RenderOrigin;
import com.stonebreak.player.Player;
import com.openmason.engine.rendering.shaders.ShaderProgram;
import org.joml.Matrix4f;
import org.joml.Vector2f;
import org.joml.Vector3i;
import org.joml.Vector4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.*;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL20.*;

/**
 * Specialized renderer for block-related rendering operations.
 * Handles block crack overlays, block drops, and block breaking animations.
 */
public class BlockRenderer {
    private int crackTextureId;
    private int blockOverlayVao;
    /**
     * Crack overlays for neighbour-driven shapes, by the stamp they wrap: {vao, vbo, vertexCount};
     * built on first use. Stamps are baked once at startup, so identity is a stable key.
     */
    /** Crack overlays of neighbour-shaped cells, by the native shape they draw. */
    private record ShapeKey(int shape, int turns, int mask) {
    }

    private final java.util.Map<ShapeKey, int[]> shapedOverlays = new java.util.HashMap<>();

    public BlockRenderer() {
        initialize();
    }
    
    private void initialize() {
        createCrackTexture();
        createBlockOverlayVao();
    }
    
    
    /**
     * Renders block crack overlay on the block being broken by the player.
     */
    public void renderBlockCrackOverlay(Player player, ShaderProgram shaderProgram, Matrix4f projectionMatrix) {
        Vector3i breakingBlock = player.getBreakingBlock();
        if (breakingBlock == null) {
            return; // No block being broken
        }
        
        float progress = player.getBreakingProgress();
        if (progress <= 0.0f) {
            return; // No progress yet
        }
        
        // Calculate crack stage (0-9) with smoother transitions
        float exactStage = Math.min(9.0f, progress * 10.0f);
        int crackStage = (int) exactStage;
        
        // Add small offset to prevent flickering between stages
        if (exactStage > crackStage + 0.1f) {
            crackStage = Math.min(9, crackStage + 1);
        }
        
        // Enable blending for crack overlay
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        
        // Disable depth writing but keep depth testing to avoid z-fighting
        glDepthMask(false);
        glEnable(GL_DEPTH_TEST);
        
        // Enable polygon offset to prevent z-fighting
        glEnable(GL_POLYGON_OFFSET_FILL);
        glPolygonOffset(-1.0f, -1.0f);
        
        // Use shader program
        shaderProgram.bind();
        
        // Set uniforms for overlay rendering
        shaderProgram.setUniform("projectionMatrix", projectionMatrix);
        shaderProgram.setUniform("viewMatrix", player.getViewMatrix());
        shaderProgram.setUniform("u_useSolidColor", false);
        shaderProgram.setUniform("u_isText", false);
        shaderProgram.setUniform("u_transformUVsForItem", false);
        shaderProgram.setUniform("u_isUIElement", true); // Treat crack overlay as UI element to disable water waves
        shaderProgram.setUniform("texture_sampler", 0);
        
        // Bind crack texture
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, crackTextureId);
        
        // Set up texture coordinates for the specific crack stage
        float vOffset = crackStage / 10.0f; // V offset for the crack stage
        float vScale = 1.0f / 10.0f; // V scale for one crack stage
        
        // Apply texture coordinate transformation for crack stage
        shaderProgram.setUniform("u_transformUVsForItem", true);
        shaderProgram.setUniform("u_atlasUVOffset", new Vector2f(0.0f, vOffset));
        shaderProgram.setUniform("u_atlasUVScale", new Vector2f(1.0f, vScale));
        
        // Overlay volume: the unit cell by default; animated blocks (doors)
        // stretch the crack over the whole model's AABB — the full 2-tall
        // panel in its current pose, not just the anchor cell; slabs and
        // walls wrap each box they are made of.
        float minX = breakingBlock.x;
        float minY = breakingBlock.y;
        float minZ = breakingBlock.z;
        float sizeX = 1.0f;
        float sizeY = 1.0f;
        float sizeZ = 1.0f;
        int[] shaped = null;
        java.util.List<float[]> partialBoxes = null;
        com.stonebreak.world.World world = com.stonebreak.core.Game.getWorld();
        if (world != null) {
            com.stonebreak.blocks.BlockType bt =
                    world.getBlockAt(breakingBlock.x, breakingBlock.y, breakingBlock.z);
            shaped = shapedOverlay(world, breakingBlock, bt);
            if (com.stonebreak.blocks.anim.AnimatedBlockRegistry.isAnimatedType(bt)) {
                float[] b = com.stonebreak.blocks.anim.AnimatedBlockShapes
                        .worldAabb(world, breakingBlock.x, breakingBlock.y, breakingBlock.z, bt);
                minX = b[0];
                minY = b[1];
                minZ = b[2];
                sizeX = b[3] - b[0];
                sizeY = b[4] - b[1];
                sizeZ = b[5] - b[2];
            } else if (bt == com.stonebreak.blocks.BlockType.TILLED_DIRT) {
                sizeY = bt.getCollisionHeight();
            } else if (bt.fillsHalf()) {
                partialBoxes = java.util.List.of(com.stonebreak.blocks.slabs.HalfCell
                        .at(world, breakingBlock.x, breakingBlock.y, breakingBlock.z).breakBox(player.isBreakingHighHalf()));
            } else if (bt.isPartialBlock()) {
                partialBoxes = com.stonebreak.blocks.stairs.StairShape.of(bt).cellBoxes(com.stonebreak.blocks.BlockMeta.facing(
                        world.getRawBlockStateAt(breakingBlock.x, breakingBlock.y, breakingBlock.z)));
            }
        }

        // Center-inflate slightly so the overlay never z-fights the surface it
        // wraps — an absolute margin, because relative scaling is useless on
        // the door panel's 0.1-thin axis.
        final float inflate = 0.012f;
        // Set color with some transparency
        shaderProgram.setUniform("u_color", new Vector4f(1.0f, 1.0f, 1.0f, 0.8f));
        
        // Render the block overlay: a neighbour-shaped block (rounded leaf) wraps its own
        // shape, anything else the cube
        if (partialBoxes != null) {
            GL30.glBindVertexArray(blockOverlayVao);
            float[] drawn = null;
            for (float[] b : partialBoxes) {
                if (java.util.Arrays.equals(b, drawn)) continue; // one box per triangle: a quad's two are the same
                drawn = b;
                shaderProgram.setUniform("viewMatrix", overlayView(player, minX + b[0], minY + b[1], minZ + b[2],
                        b[3] - b[0], b[4] - b[1], b[5] - b[2], inflate));
                glDrawElements(GL_TRIANGLES, 36, GL_UNSIGNED_INT, 0);
            }
        } else if (shaped != null) {
            shaderProgram.setUniform("viewMatrix", overlayView(player, minX, minY, minZ, sizeX, sizeY, sizeZ, inflate));
            GL30.glBindVertexArray(shaped[0]);
            glDrawArrays(GL_TRIANGLES, 0, shaped[2]);
        } else {
            shaderProgram.setUniform("viewMatrix", overlayView(player, minX, minY, minZ, sizeX, sizeY, sizeZ, inflate));
            GL30.glBindVertexArray(blockOverlayVao);
            glDrawElements(GL_TRIANGLES, 36, GL_UNSIGNED_INT, 0);
        }
        GL30.glBindVertexArray(0);
        
        // Restore state
        glDepthMask(true);
        glDisable(GL_BLEND);
        glDisable(GL_POLYGON_OFFSET_FILL);
        glBindTexture(GL_TEXTURE_2D, 0);

        // Reset shader state. The view matrix carried the overlay's model
        // transform; glass and ice draw after this with the same shader, so
        // leaving it would shift them by the cracked block's position.
        shaderProgram.setUniform("viewMatrix", player.getViewMatrix());
        shaderProgram.setUniform("u_transformUVsForItem", false);
        shaderProgram.setUniform("u_isUIElement", false); // Restore world rendering state

        shaderProgram.unbind();
    }

    /** View × model for the unit overlay cube stretched over a world box, grown by {@code inflate} about its centre. */
    private static Matrix4f overlayView(Player player, float minX, float minY, float minZ,
                                        float sizeX, float sizeY, float sizeZ, float inflate) {
        Matrix4f model = RenderOrigin
            .modelAt(minX - inflate * 0.5f, minY - inflate * 0.5f, minZ - inflate * 0.5f)
            .scale(sizeX + inflate, sizeY + inflate, sizeZ + inflate);
        return new Matrix4f(player.getViewMatrix()).mul(model);
    }

    /**
     * Creates the crack texture with multiple crack stages.
     */
    private void createCrackTexture() {
        int texWidth = 16;
        int texHeight = 16 * 10; // 10 crack stages vertically
        ByteBuffer buffer = BufferUtils.createByteBuffer(texWidth * texHeight * 4); // RGBA
        
        for (int stage = 0; stage < 10; stage++) {
            for (int y = 0; y < 16; y++) {
                for (int x = 0; x < 16; x++) {
                    byte r = 0, g = 0, b = 0, a = 0;
                    
                    // Create realistic crack pattern based on stage and position
                    float intensity = (stage + 1) / 10.0f;
                    
                    // Create organic-looking cracks using multiple crack paths
                    boolean isCrack = generateCrackPattern(x, y, stage);
                    
                    if (isCrack) {
                        r = g = b = 0; // Black cracks
                        a = (byte) (intensity * 200); // More visible as stage increases
                    }
                    
                    buffer.put(r);
                    buffer.put(g);
                    buffer.put(b);
                    buffer.put(a);
                }
            }
        }
        buffer.flip();
        
        crackTextureId = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, crackTextureId);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_REPEAT);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, texWidth, texHeight, 0, GL_RGBA, GL_UNSIGNED_BYTE, buffer);
        glBindTexture(GL_TEXTURE_2D, 0);
    }
    
    /**
     * Generates realistic crack patterns for block breaking animation.
     * Creates organic-looking cracks that branch and spread as breaking progresses.
     */
    private boolean generateCrackPattern(int x, int y, int stage) {
        if (stage == 0) return false;
        
        // Define crack centers and paths for organic crack generation
        int centerX = 8, centerY = 8;
        
        // Stage 1-2: Initial small cracks from center
        if (stage >= 1) {
            // Main crack lines from center
            if (isOnCrackLine(x, y, centerX, centerY, centerX + 3, centerY - 2, 1)) return true;
            if (isOnCrackLine(x, y, centerX, centerY, centerX - 2, centerY + 3, 1)) return true;
        }
        
        // Stage 3-4: Extend cracks and add branches
        if (stage >= 3) {
            if (isOnCrackLine(x, y, centerX + 3, centerY - 2, centerX + 6, centerY - 4, 1)) return true;
            if (isOnCrackLine(x, y, centerX - 2, centerY + 3, centerX - 4, centerY + 6, 1)) return true;
            // Add branching cracks
            if (isOnCrackLine(x, y, centerX + 1, centerY - 1, centerX + 4, centerY + 2, 1)) return true;
            if (isOnCrackLine(x, y, centerX - 1, centerY + 1, centerX - 3, centerY - 2, 1)) return true;
        }
        
        // Stage 5-6: More extensive cracking
        if (stage >= 5) {
            if (isOnCrackLine(x, y, centerX + 6, centerY - 4, centerX + 8, centerY - 6, 1)) return true;
            if (isOnCrackLine(x, y, centerX - 4, centerY + 6, centerX - 6, centerY + 8, 1)) return true;
            if (isOnCrackLine(x, y, centerX + 4, centerY + 2, centerX + 7, centerY + 5, 1)) return true;
            if (isOnCrackLine(x, y, centerX - 3, centerY - 2, centerX - 6, centerY - 5, 1)) return true;
            // Add perpendicular branches
            if (isOnCrackLine(x, y, centerX + 2, centerY, centerX + 2, centerY - 4, 1)) return true;
            if (isOnCrackLine(x, y, centerX, centerY + 2, centerX - 4, centerY + 2, 1)) return true;
        }
        
        // Stage 7-8: Heavy cracking with web pattern
        if (stage >= 7) {
            if (isOnCrackLine(x, y, centerX, centerY - 3, centerX + 5, centerY - 6, 1)) return true;
            if (isOnCrackLine(x, y, centerX - 3, centerY, centerX - 6, centerY + 5, 1)) return true;
            if (isOnCrackLine(x, y, centerX + 5, centerY, centerX + 8, centerY - 3, 1)) return true;
            if (isOnCrackLine(x, y, centerX, centerY + 5, centerX - 3, centerY + 8, 1)) return true;
            // Add connecting cracks between main lines
            if (isOnCrackLine(x, y, centerX + 3, centerY - 1, centerX + 1, centerY + 3, 1)) return true;
            if (isOnCrackLine(x, y, centerX - 1, centerY - 3, centerX - 3, centerY + 1, 1)) return true;
        }
        
        // Stage 9: Maximum cracking with detailed fractures
        if (stage >= 9) {
            // Add fine detail cracks
            if (isOnCrackLine(x, y, centerX + 1, centerY + 1, centerX + 6, centerY + 3, 1)) return true;
            if (isOnCrackLine(x, y, centerX - 1, centerY - 1, centerX - 6, centerY - 3, 1)) return true;
            if (isOnCrackLine(x, y, centerX + 4, centerY - 1, centerX + 7, centerY + 2, 1)) return true;
            if (isOnCrackLine(x, y, centerX - 4, centerY + 1, centerX - 7, centerY - 2, 1)) return true;
            // Add edge cracks
            if (x == 0 || x == 15 || y == 0 || y == 15) {
                if ((x + y) % 3 == 0) return true;
            }
            // Add small fracture details with consistent pattern
            if ((x * 7 + y * 3) % 11 == 0 && distanceFromCenter(x, y, centerX, centerY) < 6) return true;
            // Add additional consistent detail cracks
            if ((x * 3 + y * 5) % 13 == 0 && distanceFromCenter(x, y, centerX, centerY) < 5) return true;
        }
        
        return false;
    }
    
    /**
     * Checks if a point is on a crack line with some thickness for natural appearance.
     */
    private boolean isOnCrackLine(int x, int y, int x1, int y1, int x2, int y2, int thickness) {
        // Calculate distance from point to line segment
        float A = x - x1;
        float B = y - y1;
        float C = x2 - x1;
        float D = y2 - y1;
        
        float dot = A * C + B * D;
        float lenSq = C * C + D * D;
        
        if (lenSq == 0) {
            // Line has no length, check distance to point
            return Math.abs(x - x1) <= thickness && Math.abs(y - y1) <= thickness;
        }
        
        float param = dot / lenSq;
        
        float xx, yy;
        if (param < 0) {
            xx = x1;
            yy = y1;
        } else if (param > 1) {
            xx = x2;
            yy = y2;
        } else {
            xx = x1 + param * C;
            yy = y1 + param * D;
        }
        
        float dx = x - xx;
        float dy = y - yy;
        float distance = (float) Math.sqrt(dx * dx + dy * dy);
        
        return distance <= thickness;
    }
    
    /**
     * Calculates distance from a point to the center.
     */
    private float distanceFromCenter(int x, int y, int centerX, int centerY) {
        float dx = x - centerX;
        float dy = y - centerY;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }
    
    /**
     * Creates VAO for rendering block overlay (crack) on top of blocks.
     */
    private void createBlockOverlayVao() {
        // Create a unit cube for overlaying on blocks
        float[] vertices = {
            // Front face
            0.0f, 0.0f, 1.0f,  0.0f, 0.0f,
            1.0f, 0.0f, 1.0f,  1.0f, 0.0f,
            1.0f, 1.0f, 1.0f,  1.0f, 1.0f,
            0.0f, 1.0f, 1.0f,  0.0f, 1.0f,
            // Back face
            1.0f, 0.0f, 0.0f,  0.0f, 0.0f,
            0.0f, 0.0f, 0.0f,  1.0f, 0.0f,
            0.0f, 1.0f, 0.0f,  1.0f, 1.0f,
            1.0f, 1.0f, 0.0f,  0.0f, 1.0f,
            // Top face
            0.0f, 1.0f, 0.0f,  0.0f, 0.0f,
            1.0f, 1.0f, 0.0f,  1.0f, 0.0f,
            1.0f, 1.0f, 1.0f,  1.0f, 1.0f,
            0.0f, 1.0f, 1.0f,  0.0f, 1.0f,
            // Bottom face
            0.0f, 0.0f, 1.0f,  0.0f, 0.0f,
            1.0f, 0.0f, 1.0f,  1.0f, 0.0f,
            1.0f, 0.0f, 0.0f,  1.0f, 1.0f,
            0.0f, 0.0f, 0.0f,  0.0f, 1.0f,
            // Right face
            1.0f, 0.0f, 1.0f,  0.0f, 0.0f,
            1.0f, 0.0f, 0.0f,  1.0f, 0.0f,
            1.0f, 1.0f, 0.0f,  1.0f, 1.0f,
            1.0f, 1.0f, 1.0f,  0.0f, 1.0f,
            // Left face
            0.0f, 0.0f, 0.0f,  0.0f, 0.0f,
            0.0f, 0.0f, 1.0f,  1.0f, 0.0f,
            0.0f, 1.0f, 1.0f,  1.0f, 1.0f,
            0.0f, 1.0f, 0.0f,  0.0f, 1.0f
        };
        
        int[] indices = {
            0, 1, 2, 2, 3, 0,       // Front
            4, 5, 6, 6, 7, 4,       // Back
            8, 9, 10, 10, 11, 8,    // Top
            12, 13, 14, 14, 15, 12, // Bottom
            16, 17, 18, 18, 19, 16, // Right
            20, 21, 22, 22, 23, 20  // Left
        };
        
        blockOverlayVao = GL30.glGenVertexArrays();
        GL30.glBindVertexArray(blockOverlayVao);
        
        int vbo = GL20.glGenBuffers();
        GL20.glBindBuffer(GL20.GL_ARRAY_BUFFER, vbo);
        FloatBuffer vertexBuffer = BufferUtils.createFloatBuffer(vertices.length);
        vertexBuffer.put(vertices).flip();
        GL20.glBufferData(GL20.GL_ARRAY_BUFFER, vertexBuffer, GL20.GL_STATIC_DRAW);
        
        // Position attribute (location 0)
        GL20.glVertexAttribPointer(0, 3, GL20.GL_FLOAT, false, 5 * Float.BYTES, 0);
        GL20.glEnableVertexAttribArray(0);
        // Texture coordinate attribute (location 1)
        GL20.glVertexAttribPointer(1, 2, GL20.GL_FLOAT, false, 5 * Float.BYTES, 3 * Float.BYTES);
        GL20.glEnableVertexAttribArray(1);
        
        int ibo = GL20.glGenBuffers();
        GL20.glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ibo);
        IntBuffer indexBuffer = BufferUtils.createIntBuffer(indices.length);
        indexBuffer.put(indices).flip();
        GL20.glBufferData(GL_ELEMENT_ARRAY_BUFFER, indexBuffer, GL20.GL_STATIC_DRAW);
        
        GL20.glBindBuffer(GL20.GL_ARRAY_BUFFER, 0);
        GL30.glBindVertexArray(0);
    }

    /**
     * The crack overlay for a block whose shape follows its neighbours, when the cell draws a shape rather than its
     * cube: the model the native mesher drew for it ({@code cv_shape_cell} + {@code cv_shape_quads}), so the cracks
     * hug it. Null for every other cell (it takes the cube). A breaking block is always within the detail radius,
     * where the mesher draws shapes; with Cosmetic Shapes off the cosmetic ones are unbound, so this answers null.
     */
    private int[] shapedOverlay(com.stonebreak.world.World world, Vector3i p, com.stonebreak.blocks.BlockType bt) {
        if (com.stonebreak.blocks.multipart.MultipartRegistry.of(bt) == null) {
            return null;
        }
        com.openmason.engine.voxel.world.CubeWorld voxels = world.voxels();
        if (voxels == null) {
            return null;
        }
        com.openmason.engine.voxel.world.CubeWorld.ShapeCell cell;
        try {
            cell = voxels.shapeCell(p.x, p.y, p.z);
        } catch (RuntimeException ex) {
            return null; // a library without shapes, or a closed world: plain cube cracks
        }
        if (!cell.drawsModel()) {
            return null;
        }
        return shapedOverlays.computeIfAbsent(new ShapeKey(cell.shapeId(), cell.quarterTurns(), cell.mask()),
                k -> buildOverlay(voxels.shapeQuads(k.shape(), k.turns(), k.mask())));
    }

    /**
     * Uploads a shape model's every quad (two triangles, (0,1,2) (0,2,3), as the mesher draws it) as the overlay's
     * position + UV layout. Model positions are already cell-local; their UVs are tile-local, so the crack texture
     * tiles once per face just like on the cube.
     */
    private static int[] buildOverlay(java.util.List<com.openmason.engine.voxel.world.CubeWorld.ModelQuad> quads) {
        int vertexCount = quads.size() * 6;
        FloatBuffer buffer = BufferUtils.createFloatBuffer(vertexCount * 5);
        for (var q : quads) {
            for (int c : new int[]{0, 1, 2, 0, 2, 3}) {
                buffer.put(q.pos()[c * 3]).put(q.pos()[c * 3 + 1]).put(q.pos()[c * 3 + 2])
                        .put(q.uv()[c * 2]).put(q.uv()[c * 2 + 1]);
            }
        }
        buffer.flip();
        return uploadOverlay(buffer, vertexCount);
    }

    private static int[] uploadOverlay(FloatBuffer buffer, int vertexCount) {
        int vao = GL30.glGenVertexArrays();
        GL30.glBindVertexArray(vao);
        int vbo = GL20.glGenBuffers();
        GL20.glBindBuffer(GL20.GL_ARRAY_BUFFER, vbo);
        GL20.glBufferData(GL20.GL_ARRAY_BUFFER, buffer, GL20.GL_STATIC_DRAW);
        GL20.glVertexAttribPointer(0, 3, GL20.GL_FLOAT, false, 5 * Float.BYTES, 0);
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(1, 2, GL20.GL_FLOAT, false, 5 * Float.BYTES, 3 * Float.BYTES);
        GL20.glEnableVertexAttribArray(1);
        GL20.glBindBuffer(GL20.GL_ARRAY_BUFFER, 0);
        GL30.glBindVertexArray(0);
        return new int[]{vao, vbo, vertexCount};
    }

    /**
     * Cleanup method to release resources.
     */
    public void cleanup() {
        // Delete crack texture
        if (crackTextureId != 0) {
            glDeleteTextures(crackTextureId);
            crackTextureId = 0;
        }
        
        // Delete block overlay VAO
        if (blockOverlayVao != 0) {
            GL30.glDeleteVertexArrays(blockOverlayVao);
            blockOverlayVao = 0;
        }
        for (int[] overlay : shapedOverlays.values()) {
            GL30.glDeleteVertexArrays(overlay[0]);
            GL20.glDeleteBuffers(overlay[1]);
        }
        shapedOverlays.clear();
    }
}