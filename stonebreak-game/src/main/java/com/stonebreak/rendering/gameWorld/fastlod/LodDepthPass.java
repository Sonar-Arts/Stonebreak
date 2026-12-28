package com.stonebreak.rendering.gameWorld.fastlod;

import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.openmason.engine.rendering.shaders.ShaderResourceLoader;
import com.openmason.engine.voxel.mms.mmsCore.MmsQuadCodec;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;

import java.util.List;

/**
 * Draws solid terrain twice so that it is shaded once. World.frag can discard (cut-outs, fades), and a shader
 * that both discards and writes depth is depth-tested only after it ran: every hill behind a hill was lit, shadowed
 * and fogged, four times the screen's pixels. Here a trivial shader lays down the depth first - the same vertex shader
 * ({@code gl_Position} is invariant), the same cut-outs - and the shaded draw then writes no depth, so the GPU rejects
 * hidden fragments before shading them. The picture is the same. Far terrain is drawn twice here ({@link #draw}); near
 * terrain, which is culled as it draws, natively with this shader ({@link #nearProgram}).
 *
 * <p>{@code -Dstonebreak.lodPrepass=off} and {@code -Dstonebreak.nearPrepass=off} shade straight away. GL thread only.
 */
public final class LodDepthPass {

    private static final boolean ENABLED = !"off".equalsIgnoreCase(System.getProperty("stonebreak.lodPrepass", "on"));
    private static final boolean NEAR_ENABLED = !"off".equalsIgnoreCase(System.getProperty("stonebreak.nearPrepass", "on"));

    /** What world.vert reads here: every input that can move a vertex or its texture ({@code LodDepthPassTest}). */
    static final List<String> UNIFORMS = List.of("projectionMatrix", "viewMatrix", "modelMatrix", "block_sampler", "u_quads",
            "u_transformUVsForItem", "u_cullBackQuads", "u_viewPos", "u_swayTime");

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
     * The depth shader for {@code TerrainCubes.drawCamera}, set up for this frame's camera, or 0 to shade straight away.
     * Leaves another program bound.
     *
     * @param eye       render space
     * @param cullBacks as the shading program's {@code u_cullBackQuads}
     * @param swayTime  as the shading program's {@code u_swayTime}: plants bent otherwise here lose the parts that
     *                  their own depth hides
     */
    public int nearProgram(Vector3f eye, boolean cullBacks, float swayTime) {
        if (!NEAR_ENABLED || !ready()) return 0;
        depth.bind();
        depth.setUniform("projectionMatrix", projection);
        depth.setUniform("viewMatrix", view);
        depth.setVec3("u_viewPos", eye);
        depth.setUniform("u_cullBackQuads", cullBacks);
        depth.setUniform("u_swayTime", swayTime);
        return depth.getProgramId();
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
        depth.setUniform("u_cullBackQuads", false);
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
            for (String uniform : UNIFORMS) {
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
            System.err.println("[LodDepthPass] no depth pass, terrain is shaded directly: " + e.getMessage());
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
