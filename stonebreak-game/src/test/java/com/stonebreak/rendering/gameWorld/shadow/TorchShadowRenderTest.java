package com.stonebreak.rendering.gameWorld.shadow;

import com.openmason.engine.rendering.lighting.MasonLights;
import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.openmason.engine.rendering.shaders.ShaderResourceLoader;
import com.openmason.engine.voxel.terrain.ShadowPass;
import com.stonebreak.rendering.models.entities.SbeEntityRenderer;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33.*;
import static org.mockito.Mockito.*;

/**
 * Opt-in hidden-window GL proof, including receiver shader compilation, depth-copy behavior and who is asked to cast. The depth views,
 * the cached terrain layers and the live caster copies are the engine's native pass ({@link MasonLights.PointShadows},
 * OpenMason #131); the receivers read the engine's light block ({@link MasonLights.Block}).
 */
class TorchShadowRenderTest {
    private static final float RADIUS = 9.5f;

    @Test
    void allDirectionsOccludeAndMovingShadowsDoNotLeaveTrails() {
        assumeTrue(Boolean.getBoolean("stonebreak.lighting.gl"));
        assertTrue(glfwInit(), "GLFW display unavailable");
        glfwDefaultWindowHints();
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3);
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
        long window = glfwCreateWindow(32, 32, "Torch shadow regression", 0, 0);
        assertNotEquals(0, window);
        try {
            glfwMakeContextCurrent(window);
            GL.createCapabilities();
            compileReceivers();
            verifyDepthAndMotion();
            verifyLiveCasterScheduling();
            assertEquals(GL_NO_ERROR, glGetError());
        } finally {
            // The shared block's buffer dies with this context: let the next context create its own.
            if (MasonLights.isAvailable()) MasonLights.Block.shared().close();
            GL.setCapabilities(null);
            glfwDestroyWindow(window);
            glfwTerminate();
        }
    }

    private static void verifyLiveCasterScheduling() {
        var world = mock(com.stonebreak.world.World.class);
        var registry = mock(com.stonebreak.blocks.anim.AnimatedBlockRegistry.class);
        when(world.getAnimatedBlockRegistry()).thenReturn(registry);
        when(registry.positions()).thenReturn(java.util.Set.of(new com.openmason.engine.util.BlockPos(0, 0, 0)));
        when(world.getBlockAt(0, 0, 0)).thenReturn(com.stonebreak.blocks.BlockType.TORCH_PLACED);
        var animated = mock(com.stonebreak.rendering.models.blocks.AnimatedBlockRenderer.class);
        var textures = mock(com.stonebreak.rendering.textures.BlockTextureArray.class);
        var settings = com.stonebreak.config.Settings.getInstance();
        boolean enabled = settings.getShadowsEnabled();
        String quality = settings.getShadowQuality();
        ShaderProgram receiver = new ShaderProgram();
        float[] block = new float[MasonLights.BLOCK_FLOATS];
        int[] posed = new int[3];
        try (ShadowCasters casters = new ShadowCasters();
             TorchShadowRenderer renderer = new TorchShadowRenderer(textures, casters)) {
            settings.setShadowsEnabled(true);
            settings.setShadowQuality("LOW");
            receiver.createVertexShader("#version 330 core\nvoid main(){gl_Position=vec4(0,0,0,1);}");
            receiver.createFragmentShader("#version 330 core\n"
                    + resource("/shaders/lighting/point_lights.glsl")
                    + "\nout vec4 color; void main(){color=vec4(pointLightContribution(vec3(1),vec3(0,1,0),1.0),1);}");
            receiver.link();
            for (int frame = 0; frame < 2; frame++) {
                com.stonebreak.rendering.lighting.DynamicLights.update(world, null, new org.joml.Vector3d(), frame);
                casters.begin();
                casters.add(null, 2, .5, .5, .5f, 0f, ShadowPass.POINT, (pass, caster) -> posed[0]++);
                casters.add(null, 2, .5, .5, .5f, 0f, ShadowPass.SUN, (pass, caster) -> posed[1]++);
                casters.add(null, 40, .5, .5, .5f, 0f, ShadowPass.POINT, (pass, caster) -> posed[2]++);
                glViewport(2, 3, 17, 19);
                glEnable(GL_BLEND);
                glDisable(GL_DEPTH_TEST);
                renderer.render(world, null, animated, frame);
                int[] viewport = new int[4];
                glGetIntegerv(GL_VIEWPORT, viewport);
                assertArrayEquals(new int[]{2, 3, 17, 19}, viewport);
                assertTrue(glIsEnabled(GL_BLEND));
                assertFalse(glIsEnabled(GL_DEPTH_TEST));
                assertEquals(0, glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING));
                receiver.bind();
                com.stonebreak.rendering.lighting.DynamicLights.applyTo(receiver);
                assertAttached(receiver, MasonLights.Block.shared());
                MasonLights.Block.shared().readBlock(block);
                assertEquals(1, header(block, 0), "u_pointLightCount");
                assertEquals(1, header(block, 2), "u_pointShadowsEnabled");
                receiver.unbind();
            }
            // The stationary light/terrain is cached on frame two, but what moves near the torch is posed and drawn on
            // BOTH frames, independently of daylight; what is the sun's or out of reach is not even posed.
            assertArrayEquals(new int[] {2, 0, 0}, posed);
            verify(animated, times(2)).addShadowCasters(eq(casters), any(), eq(world), any(), eq(1), anyFloat());
            settings.setShadowsEnabled(false);
            com.stonebreak.rendering.lighting.DynamicLights.update(world, null, new org.joml.Vector3d(), 2);
            renderer.render(world, null, animated, 2);
            receiver.bind();
            com.stonebreak.rendering.lighting.DynamicLights.applyTo(receiver);
            MasonLights.Block.shared().readBlock(block);
            assertEquals(0, header(block, 2), "u_pointShadowsEnabled");
        } finally {
            receiver.cleanup();
            settings.setShadowsEnabled(enabled);
            settings.setShadowQuality(quality);
            com.stonebreak.rendering.lighting.DynamicLights.update(null, null, null, 0);
        }
    }

    /** Header int {@code i} of the block (x near count, y far count, z shadows, w bounce): int bits in a float slot. */
    private static int header(float[] block, int i) {
        return Float.floatToRawIntBits(block[i]);
    }

    /** The program reads its lights from the block's binding point, and that point holds the block's buffer. */
    private static void assertAttached(ShaderProgram program, MasonLights.Block block) {
        int index = glGetUniformBlockIndex(program.getProgramId(), "MasonLights");
        assertNotEquals(GL_INVALID_INDEX, index, "receiver declares the MasonLights block");
        assertEquals(MasonLights.BINDING,
                glGetActiveUniformBlocki(program.getProgramId(), index, GL_UNIFORM_BLOCK_BINDING));
        assertEquals(block.buffer(), glGetIntegeri(GL_UNIFORM_BUFFER_BINDING, MasonLights.BINDING));
    }

    private static void compileReceivers() {
        ShaderProgram world = new ShaderProgram();
        try {
            world.createVertexShader(resource("/shaders/world/world.vert"));
            world.createFragmentShader(resource("/shaders/world/world.frag"));
            world.link();
        } finally { world.cleanup(); }
        // The water program is the engine's (OM#124) with the game's host hooks, as WaterRenderer builds it.
        ShaderProgram water = new ShaderProgram();
        try {
            water.createVertexShader(com.openmason.engine.voxel.mms.mmsCore.MmsWaterShader.vertexSource());
            water.createFragmentShader(com.openmason.engine.rendering.water.WaterShaderSource.fragment(
                    new com.openmason.engine.rendering.water.WaterShaderExtension(
                            resource("/shaders/world/water_host.glsl"))));
            water.link();
        } finally { water.cleanup(); }
        SbeEntityRenderer entities = new SbeEntityRenderer();
        try { entities.initialize(); } finally { entities.cleanup(); }
    }

    private static String resource(String path) {
        return ShaderResourceLoader.load(path, p -> TorchShadowRenderTest.class.getResourceAsStream(p));
    }

    /** The production pass settings ({@code TorchShadowRenderer}) for one light at LOW quality. */
    private static MasonLights.PointShadowSettings settings() {
        MasonLights.PointShadowSettings d = MasonLights.PointShadowSettings.defaults();
        return new MasonLights.PointShadowSettings(1, 128, RADIUS, d.nearPlane(), WorldConfiguration.CUBE_EDGE, 1f, 1f);
    }

    /** The documented face view: lookAt(light, light + axis, up) for +X, -X, +Y, -Y, +Z, -Z. */
    private static Matrix4f referenceView(Vector3f p, int face) {
        Matrix4f out = new Matrix4f();
        return switch (face) {
            case 0 -> out.setLookAt(p.x, p.y, p.z, p.x + 1, p.y, p.z, 0, -1, 0);
            case 1 -> out.setLookAt(p.x, p.y, p.z, p.x - 1, p.y, p.z, 0, -1, 0);
            case 2 -> out.setLookAt(p.x, p.y, p.z, p.x, p.y + 1, p.z, 0, 0, 1);
            case 3 -> out.setLookAt(p.x, p.y, p.z, p.x, p.y - 1, p.z, 0, 0, -1);
            case 4 -> out.setLookAt(p.x, p.y, p.z, p.x, p.y, p.z + 1, 0, -1, 0);
            case 5 -> out.setLookAt(p.x, p.y, p.z, p.x, p.y, p.z - 1, 0, -1, 0);
            default -> throw new IllegalArgumentException("face " + face);
        };
    }

    private static void assertMatrix(Matrix4f expected, Matrix4f actual, String message) {
        float[] e = expected.get(new float[16]), a = actual.get(new float[16]);
        for (int i = 0; i < 16; i++) assertEquals(e[i], a[i], 1e-5f, message + " element " + i);
    }

    private static void verifyDepthAndMotion() {
        ShaderProgram caster = DepthShader.create();
        ShaderProgram receiver = new ShaderProgram();
        int vao = glGenVertexArrays(), vbo = glGenBuffers();
        try (MasonLights.PointShadows shadows = MasonLights.PointShadows.create(settings());
             MasonLights.Block block = MasonLights.Block.create(MasonLights.BINDING)) {
            receiver.createVertexShader("""
                    #version 330 core
                    void main() {
                        vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                        gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
                    }
                    """);
            receiver.createFragmentShader("#version 330 core\n" + resource("/shaders/shadow/point_shadow.glsl") + """
                    uniform vec3 samplePosition;
                    out vec4 color;
                    void main() {
                        // A receiver facing the light (the production convention): with a zero normal the
                        // shader has no receiver plane and answers "lit" (its tangency guard).
                        vec3 normal = normalize(-samplePosition);
                        float visibility = pointShadowVisibility(samplePosition, normal, vec3(0), 9.5, 0);
                        color = vec4(vec3(visibility), 1);
                    }
                    """);
            receiver.link();
            block.attach(receiver.getProgramId(), MasonLights.POINT_SHADOW_UNIT, MasonLights.INDIRECT_UNIT);
            block.publish(0, 0, 0, RADIUS, 0.95f, 0.3f, 1f);
            block.setFlags(true, false);
            glBindVertexArray(vao);
            glBindBuffer(GL_ARRAY_BUFFER, vbo);
            glVertexAttribPointer(0, 3, GL_FLOAT, false, 0, 0);
            glEnableVertexAttribArray(0);
            glDisable(GL_CULL_FACE);
            glDisable(GL_BLEND);
            Vector3f origin = new Vector3f();
            float[] light = {origin.x, origin.y, origin.z};
            Matrix4f projection = new Matrix4f().setPerspective((float) Math.PI / 2f, 1f, 0.05f, RADIUS);
            Matrix4f[] views = new Matrix4f[MasonLights.SHADOW_FACES];

            // Frame 1: the light has no cached terrain, so every face redraws it (the stationary wall).
            shadows.plan(0, 0, 0, light, 1);
            shadows.begin();
            for (int face = 0; face < MasonLights.SHADOW_FACES; face++) {
                MasonLights.View plan = shadows.view(0, face);
                assertTrue(plan.refresh(), "first frame draws face " + face + "'s terrain");
                assertEquals(face, plan.layer());
                views[face] = new Matrix4f().set(plan.view());
                assertMatrix(referenceView(origin, face), views[face], "view of face " + face);
                assertMatrix(projection, new Matrix4f().set(plan.projection()), "projection of face " + face);
                Matrix4f viewProjection = new Matrix4f().set(plan.viewProjection());
                assertMatrix(new Matrix4f(projection).mul(views[face]), viewProjection, "view-projection " + face);
                shadows.terrain(0, face);
                drawBlocker(caster, viewProjection, views[face], 1f);
                shadows.casters(0, face);
            }
            shadows.end(MasonLights.POINT_SHADOW_UNIT);
            for (int face = 0; face < 6; face++) {
                Matrix4f inverse = new Matrix4f(views[face]).invert();
                assertVisibility(receiver, inverse.transformPosition(new Vector3f(0, 0, -3)), false);
                assertVisibility(receiver, inverse.transformPosition(new Vector3f(0, 0, -1)), true);
                assertVisibility(receiver, inverse.transformPosition(new Vector3f(2.7f, 0, -3)), true);
                float edgeVisibility = readVisibility(receiver, inverse.transformPosition(new Vector3f(1.5f, 0, -3)));
                assertTrue(edgeVisibility > .05f && edgeVisibility < .95f,
                        "finite filtering footprint softens the silhouette on face " + face);
            }

            // Frame 2: a moving caster now covers the previously open edge of +X, drawn onto a copy of the
            // cached terrain (which is not redrawn: the light did not move).
            long refreshes = shadows.refreshes();
            Vector3f edge = new Matrix4f(views[0]).invert().transformPosition(new Vector3f(2.7f, 0, -3));
            renderCasterFrame(shadows, light, caster, 2f);
            assertVisibility(receiver, edge, false);
            // Frame 3: the caster left. Re-copying the cached terrain must erase its old shadow while
            // preserving the stationary wall.
            renderCasterFrame(shadows, light, caster, 0f);
            assertEquals(refreshes, shadows.refreshes(), "the stationary terrain stays cached");
            assertVisibility(receiver, edge, true);
            assertVisibility(receiver, new Vector3f(3, 0, 0), false);
            block.setFlags(false, false);
            assertVisibility(receiver, new Vector3f(3, 0, 0), true);
        } finally {
            glBindVertexArray(0);
            glDeleteBuffers(vbo);
            glDeleteVertexArrays(vao);
            caster.cleanup();
            receiver.cleanup();
        }
    }

    /** A frame with a cached light: every face copies its terrain, the +X face also gets the moving caster. */
    private static void renderCasterFrame(MasonLights.PointShadows shadows, float[] light, ShaderProgram caster,
                                          float halfSize) {
        shadows.plan(0, 0, 0, light, 1);
        shadows.begin();
        for (int face = 0; face < MasonLights.SHADOW_FACES; face++) {
            MasonLights.View plan = shadows.view(0, face);
            assertFalse(plan.refresh(), "a still light keeps face " + face + "'s terrain cached");
            Matrix4f view = new Matrix4f().set(plan.view());
            Matrix4f viewProjection = new Matrix4f().set(plan.viewProjection());
            shadows.casters(0, face);
            if (face == 0 && halfSize > 0) drawBlocker(caster, viewProjection, view, halfSize);
        }
        shadows.end(MasonLights.POINT_SHADOW_UNIT);
    }

    private static void drawBlocker(ShaderProgram caster, Matrix4f viewProjection, Matrix4f view, float halfSize) {
        Matrix4f inverse = new Matrix4f(view).invert();
        float[] vertices = new float[18];
        int[] corners = {0, 1, 2, 0, 2, 3};
        Vector3f[] points = {new Vector3f(-halfSize, -halfSize, -2), new Vector3f(halfSize, -halfSize, -2),
                new Vector3f(halfSize, halfSize, -2), new Vector3f(-halfSize, halfSize, -2)};
        for (int i = 0; i < corners.length; i++) {
            Vector3f p = inverse.transformPosition(new Vector3f(points[corners[i]]));
            vertices[i * 3] = p.x; vertices[i * 3 + 1] = p.y; vertices[i * 3 + 2] = p.z;
        }
        glBufferData(GL_ARRAY_BUFFER, vertices, GL_STREAM_DRAW);
        glEnable(GL_DEPTH_TEST);
        glDepthMask(true);
        caster.bind();
        caster.setUniform("u_lightViewProj", viewProjection);
        glDrawArrays(GL_TRIANGLES, 0, 6);
    }

    private static void assertVisibility(ShaderProgram receiver, Vector3f position, boolean lit) {
        assertEquals(lit ? 1f : 0f, readVisibility(receiver, position), .02f, "visibility at " + position);
    }

    private static float readVisibility(ShaderProgram receiver, Vector3f position) {
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glViewport(0, 0, 32, 32);
        glDisable(GL_DEPTH_TEST);
        receiver.bind();
        receiver.setVec3("samplePosition", position);
        glDrawArrays(GL_TRIANGLES, 0, 3);
        float[] pixel = new float[4];
        glReadPixels(16, 16, 1, 1, GL_RGBA, GL_FLOAT, pixel);
        return pixel[0];
    }
}
