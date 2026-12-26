package com.stonebreak.rendering.gameWorld.fastlod;

import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.openmason.engine.rendering.shaders.ShaderResourceLoader;
import com.openmason.engine.voxel.mms.mmsCore.MmsQuadCodec;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.lwjgl.opengl.GL11;

/**
 * Draws solid far terrain twice so that it is shaded once. World.frag can discard (cut-outs, fades), and a shader
 * that both discards and writes depth is depth-tested only after it ran: every hill behind a hill was lit, shadowed
 * and fogged, four times the screen's pixels. Here a trivial shader lays down the depth first - the same vertex shader
 * ({@code gl_Position} is invariant), the same cut-outs - and the shaded draw then writes no depth, so the GPU rejects
 * hidden fragments before shading them. The picture is the same.
 *
 * <p>{@code -Dstonebreak.lodPrepass=off} shades straight away. GL thread only.
 */
public final class LodDepthPass {

    private static final boolean ENABLED = !"off".equalsIgnoreCase(System.getProperty("stonebreak.lodPrepass", "on"));

    private final Matrix4f projection = new Matrix4f();
    private final Matrix4f view = new Matrix4f();
    private ShaderProgram depth;
    private boolean failed;

    /** This frame's camera, render space; before the first {@link #draw}. */
    public void setCamera(Matrix4fc projection, Matrix4fc view) {
        this.projection.set(projection);
        this.view.set(view);
    }

    /**
     * Runs {@code draws} for depth, then again shaded by {@code shader}, which stays bound. {@code draws} must issue
     * the same solid terrain both times and set no uniforms.
     */
    void draw(ShaderProgram shader, Runnable draws) {
        if (!ENABLED || !ready()) {
            draws.run();
            return;
        }
        depth.bind();
        depth.setUniform("projectionMatrix", projection);
        depth.setUniform("viewMatrix", view);
        GL11.glColorMask(false, false, false, false);
        draws.run();
        GL11.glColorMask(true, true, true, true);

        shader.bind();
        GL11.glDepthMask(false);
        GL11.glDepthFunc(GL11.GL_LEQUAL); // equal to its own depth; anything nearer still hides it
        draws.run();
        GL11.glDepthFunc(GL11.GL_LESS);
        GL11.glDepthMask(true);
    }

    private boolean ready() {
        if (depth != null) return true;
        if (failed) return false;
        try {
            ShaderProgram p = new ShaderProgram();
            p.createVertexShader(load("/shaders/world/world.vert"));
            p.createFragmentShader(load("/shaders/world/lod_depth.frag"));
            p.link();
            p.bind();
            for (String uniform : new String[] {"projectionMatrix", "viewMatrix", "modelMatrix", "block_sampler", "u_quads",
                    "u_transformUVsForItem", "u_cullBackQuads"}) {
                p.createUniform(uniform);
            }
            p.setUniform("modelMatrix", new Matrix4f());
            p.setUniform("block_sampler", 1);
            p.setUniform("u_quads", MmsQuadCodec.QUAD_TEXTURE_UNIT);
            p.setUniform("u_transformUVsForItem", false);
            p.setUniform("u_cullBackQuads", false);
            depth = p;
        } catch (Exception e) {
            failed = true;
            System.err.println("[LodDepthPass] no depth pass, far terrain is shaded directly: " + e.getMessage());
        }
        return depth != null;
    }

    private static String load(String path) {
        return ShaderResourceLoader.load(path, p -> LodDepthPass.class.getResourceAsStream(p));
    }

    public void cleanup() {
        if (depth != null) depth.cleanup();
        depth = null;
    }
}
