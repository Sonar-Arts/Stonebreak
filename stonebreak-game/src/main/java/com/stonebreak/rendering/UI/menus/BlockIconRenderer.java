package com.stonebreak.rendering.UI.menus;

import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.rendering.sbo.SBOHandMeshRegistry;
import com.stonebreak.rendering.textures.BlockTextureArray;
import org.joml.Matrix4f;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL13.*;
import static org.lwjgl.opengl.GL20.*;
import static org.lwjgl.opengl.GL30.*;

/**
 * Draws the 3D icon of a block, a cube or its model, with the world shader over a square thumbnail cell
 * ({@link com.openmason.engine.rendering.model.draw.ThumbnailTarget}) seen from above at three-quarters.
 */
public class BlockIconRenderer {

    /** Half the height of what the icon's camera sees, blocks. */
    private static final float HALF_VIEW = 0.6f;

    private final BlockTextureArray blockTextureArray;
    private final SBOHandMeshRegistry sboHandMeshRegistry;

    /** @param sboHandMeshRegistry null when no SBO blocks loaded: then there are no icons */
    public BlockIconRenderer(BlockTextureArray blockTextureArray, SBOHandMeshRegistry sboHandMeshRegistry) {
        this.blockTextureArray = blockTextureArray;
        this.sboHandMeshRegistry = sboHandMeshRegistry;
    }

    /** Draws {@code type}'s icon into the bound cell, whose depth is clear and tested. */
    public void draw(ShaderProgram shaderProgram, BlockType type) {
        if (sboHandMeshRegistry == null || !SBOHandMeshRegistry.isDisplayable(type)) return;
        int previousProgram = glGetInteger(GL_CURRENT_PROGRAM);
        int previousVao = glGetInteger(GL_VERTEX_ARRAY_BINDING);
        if (type.isLeaves() && type.isTransparent()) {
            glEnable(GL_BLEND); // the cell puts it back
            glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        }
        configure(shaderProgram);
        drawMesh(shaderProgram, type);
        shaderProgram.setUniform("u_isUIElement", false);
        shaderProgram.setUniform("u_useTextureArray", false);
        glUseProgram(previousProgram);
        glBindVertexArray(previousVao);
    }

    /** The world shader as an icon needs it, whatever the world and hand draws before left in it. */
    private void configure(ShaderProgram shaderProgram) {
        shaderProgram.bind();
        shaderProgram.setUniform("u_useSolidColor", false);
        shaderProgram.setUniform("u_isText", false);
        shaderProgram.setUniform("u_transformUVsForItem", false);
        shaderProgram.setUniform("u_isUIElement", true); // moderate brightness instead of the world's light
        // The transparent pass leaves 1, and an opaque icon would be discarded.
        shaderProgram.setUniform("u_renderPass", 0);
        shaderProgram.setUniform("modelMatrix", new Matrix4f());
        // A dim one (about 0) would draw the icon near-black.
        shaderProgram.setUniform("u_playerLight", -1.0f);
        shaderProgram.setUniform("projectionMatrix",
                new Matrix4f().ortho(-HALF_VIEW, HALF_VIEW, -HALF_VIEW, HALF_VIEW, 0.1f, 10.0f));
        shaderProgram.setUniform("viewMatrix", new Matrix4f().translate(0, 0, -1.5f)
                .rotate((float) Math.toRadians(30.0f), 1.0f, 0.0f, 0.0f)
                .rotate((float) Math.toRadians(-45.0f), 0.0f, 1.0f, 0.0f)
                .scale(0.8f));
        glActiveTexture(GL_TEXTURE1);
        blockTextureArray.bind();
        glActiveTexture(GL_TEXTURE0);
        shaderProgram.setUniform("texture_sampler", 0);
        shaderProgram.setUniform("block_sampler", 1);
        shaderProgram.setUniform("u_useTextureArray", true);
    }

    /** Blocks with an SBO display mesh (flower crosses, the door panel) show their model, others a cube. */
    private void drawMesh(ShaderProgram shaderProgram, BlockType type) {
        // Flower and pane / X meshes carry no per-vertex alpha flag — force alpha test.
        shaderProgram.setUniform("u_forceAlphaTest", sboHandMeshRegistry.isCutoutMesh(type));
        sboHandMeshRegistry.getMesh(type).draw();
        shaderProgram.setUniform("u_forceAlphaTest", false);
    }
}
