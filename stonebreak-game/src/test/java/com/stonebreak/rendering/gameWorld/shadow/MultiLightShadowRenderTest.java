package com.stonebreak.rendering.gameWorld.shadow;

import com.openmason.engine.rendering.lighting.MasonLights;
import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.openmason.engine.rendering.shaders.ShaderResourceLoader;
import com.stonebreak.rendering.lighting.PointLightGlsl;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33.*;

/**
 * Real per-light depth maps + production lighting math, read back without 8-bit clipping. The depth maps are drawn
 * by the engine's native point-shadow pass ({@link MasonLights.PointShadows}, OpenMason #131) and the lights read
 * from its {@code MasonLights} block, so a light's shadow and bounce slot is its index in the published list. Each
 * "frame" plans the lights, draws the static scene into the cached terrain layers of refreshing lights and the moving
 * object onto the live copies, then publishes the same list, as the game does every frame.
 */
class MultiLightShadowRenderTest {
    private static final float RADIUS = 9.5f;
    /** The game's light-block values (DynamicLights): the soft cap and the ambient range of daylight suppression. */
    private static final float SOFT_CAP = 0.95f, NIGHT_AMBIENT = 0.3f, DAY_AMBIENT = 1f;
    private static final Vector3f LEFT = new Vector3f(-2, 3, -2);
    private static final Vector3f RIGHT = new Vector3f(2, 3, -2);
    private static final Vector3f ALBEDO = new Vector3f(.8f, .6f, .4f);
    private static final Vector3f BASE = new Vector3f(.08f, .06f, .04f);
    private static final Vector3f OPEN = new Vector3f(0, 0, -3);
    private static final Vector3f WARM = new Vector3f(1, .25f, .05f);
    private static final Vector3f COOL = new Vector3f(.1f, .3f, 1);
    private static final Vector3f WHITE = new Vector3f(1);
    private static final int LAST_SLOT = PointLightGlsl.MAX_LIGHTS - 1;
    private static final int[] BOX_INDICES = {0,1,2, 0,2,3, 4,6,5, 4,7,6, 0,4,5, 0,5,1,
            3,2,6, 3,6,7, 0,3,7, 0,7,4, 1,5,6, 1,6,2};
    private long window;
    private int vao, vbo, colorFbo, colorTexture;
    private ShaderProgram caster, receiver;
    private MasonLights.PointShadows shadows;
    private MasonLights.Block block;
    private MasonLights.Indirect indirect;

    /** The published list, in slot order. */
    private final Vector3f[] positions = new Vector3f[PointLightGlsl.MAX_LIGHTS];
    private final Vector3f[] colors = new Vector3f[PointLightGlsl.MAX_LIGHTS];
    private int lightCount;
    /** Static geometry (cached per light) and the moving object (drawn every frame); null = none. */
    private float[] terrain, object;
    /** Whether the last frame redrew any light's cached terrain. */
    private boolean lastFrameRefreshed;

    @BeforeEach
    void createContextAndScene() {
        assumeTrue(Boolean.getBoolean("stonebreak.lighting.gl"));
        assertTrue(glfwInit(), "GLFW display unavailable");
        glfwDefaultWindowHints();
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3);
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
        window = glfwCreateWindow(16, 16, "Multiple light regression", 0, 0);
        assertNotEquals(0, window);
        glfwMakeContextCurrent(window);
        GL.createCapabilities();
        caster = ChunkShadowShader.create();
        receiver = new ShaderProgram();
        receiver.createVertexShader("""
                #version 330 core
                void main() {
                    vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
                }
                """);
        receiver.createFragmentShader("#version 330 core\n"
                + ShaderResourceLoader.load("/shaders/lighting/point_lights.glsl",
                        p -> MultiLightShadowRenderTest.class.getResourceAsStream(p))
                + """
                uniform vec3 samplePosition, sampleNormal, baseLight, albedo;
                uniform float ambient, skyExposure, sunVisibility;
                uniform int composite;
                out vec4 color;
                void main() {
                    if (composite == 2) {
                        // The first and the last slot's visibility (the two sources of most tests).
                        const int last = MAX_POINT_LIGHTS - 1;
                        color = vec4(pointShadowVisibility(samplePosition, sampleNormal,
                                u_pointLightPos[0].xyz, 9.5, int(u_pointLightColor[0].w)),
                                pointShadowVisibility(samplePosition, sampleNormal,
                                u_pointLightPos[last].xyz, 9.5, int(u_pointLightColor[last].w)), 0, 1);
                        return;
                    }
                    vec3 torch = pointLightContribution(samplePosition, sampleNormal,
                            pointLightWeight(ambient, skyExposure, sunVisibility));
                    color = vec4(composite == 0 ? torch : applyPointLight(baseLight, albedo, torch), 1);
                }
                """);
        receiver.link();
        block = MasonLights.Block.create(MasonLights.BINDING);
        block.attach(receiver.getProgramId(), MasonLights.POINT_SHADOW_UNIT, MasonLights.INDIRECT_UNIT);
        block.setFlags(true, false);
        receiver.bind();
        receiver.setFloat("ambient", .3f);
        receiver.setFloat("skyExposure", 1);
        receiver.setFloat("sunVisibility", 1);
        receiver.setVec3("baseLight", BASE);
        receiver.setVec3("albedo", ALBEDO);
        receiver.setVec3("sampleNormal", new Vector3f(0, 1, 0));

        vao = glGenVertexArrays();
        vbo = glGenBuffers();
        glBindVertexArray(vao);
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        glVertexAttribPointer(0, 3, GL_FLOAT, false, 0, 0);
        glEnableVertexAttribArray(0);
        glVertexAttrib4f(5, 0, 0, 0, 1);
        glDisable(GL_CULL_FACE);
        glDisable(GL_BLEND);
        shadows = MasonLights.PointShadows.create(settings(128));

        colorTexture = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, colorTexture);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA32F, 1, 1, 0, GL_RGBA, GL_FLOAT, (java.nio.ByteBuffer) null);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        colorFbo = glGenFramebuffers();
        glBindFramebuffer(GL_FRAMEBUFFER, colorFbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, colorTexture, 0);
        glDrawBuffer(GL_COLOR_ATTACHMENT0);
        glReadBuffer(GL_COLOR_ATTACHMENT0);
        assertEquals(GL_FRAMEBUFFER_COMPLETE, glCheckFramebufferStatus(GL_FRAMEBUFFER));
    }

    @AfterEach
    void cleanup() {
        if (window == 0) return;
        if (indirect != null) indirect.close();
        if (shadows != null) shadows.close();
        if (block != null) block.close();
        if (caster != null) caster.cleanup();
        if (receiver != null) receiver.cleanup();
        glDeleteFramebuffers(colorFbo);
        glDeleteTextures(colorTexture);
        glDeleteBuffers(vbo);
        glDeleteVertexArrays(vao);
        int error = glGetError();
        GL.setCapabilities(null);
        glfwDestroyWindow(window);
        glfwTerminate();
        assertEquals(GL_NO_ERROR, error);
    }

    /** The production pass settings ({@code TorchShadowRenderer}): its capacity, reach and caster bias. */
    private static MasonLights.PointShadowSettings settings(int resolution) {
        MasonLights.PointShadowSettings d = MasonLights.PointShadowSettings.defaults();
        return new MasonLights.PointShadowSettings(PointLightGlsl.MAX_LIGHTS, resolution, RADIUS, d.nearPlane(),
                WorldConfiguration.CUBE_EDGE, 1f, 1f);
    }

    @Test
    void oneObjectCastsTwoIndependentShadowsAndOverlapsPreserveAmbient() {
        renderObject(0);
        Vector3f leftShadow = new Vector3f(1, 0, 1);
        Vector3f rightShadow = new Vector3f(-1, 0, 1);
        for (Vector3f point : new Vector3f[]{leftShadow, rightShadow, OPEN}) {
            setLights(true, false, false);
            Vector3f a = sample(point, false);
            setLights(false, true, false);
            Vector3f b = sample(point, false);
            setLights(true, true, false);
            Vector3f combined = sample(point, false);
            assertColor(new Vector3f(a).add(b), combined, "sum of individually shadowed sources");
            if (point == leftShadow) {
                assertColor(new Vector3f(), a, "left light blocked by object");
                assertTrue(b.length() > .05f, "right light fills left light's shadow");
            } else if (point == rightShadow) {
                assertColor(new Vector3f(), b, "right light blocked by object");
                assertTrue(a.length() > .05f, "left light fills right light's shadow");
            } else {
                assertTrue(a.length() > .05f && b.length() > .05f, "both lights reach open ground");
            }
            Vector3f shaded = sample(point, true);
            setLights(true, true, true);
            assertColor(combined, sample(point, false), "source order must not change shadow ownership");
            assertColor(shaded, sample(point, true), "source order must not change final brightness");
        }
        setLights(true, true, false);
        assertColor(new Vector3f(), sample(new Vector3f(), false), "both lights blocked");
        assertColor(BASE, sample(new Vector3f(), true), "overlapping shadows do not subtract ambient twice");

        setLights(false, true, false);
        Vector3f rightOnly = sample(leftShadow, false);
        // The left source goes away: the right one is now the only light (slot 0), and its shadow follows it.
        lightCount = 1;
        positions[0] = new Vector3f(RIGHT);
        colors[0] = new Vector3f(COOL);
        frame();
        assertColor(rightOnly, sample(leftShadow, false), "removing a source preserves the remaining source's shadow");
        assertColor(new Vector3f(), sample(rightShadow, false), "removed sources cannot leave residual illumination");

        setLights(true, true, false);
        renderObject(10); // Same two sources, but the moving caster leaves their paths.
        assertFalse(lastFrameRefreshed, "still sources keep their terrain cached; only the caster is redrawn");
        Vector3f moved = sample(leftShadow, false);
        block.setFlags(false, false);
        assertColor(sample(leftShadow, false), moved, "neither source retains the object's old shadow");
    }

    @Test
    void enclosedRoomWallsAndCeilingDoNotShadowThemselves() {
        Vector3f left = new Vector3f(-2.8f, 2.2f, -1.3f);
        Vector3f right = new Vector3f(.4f, 2.8f, 2.85f);
        float[] room = {-3,0,-3, 3,0,-3, 3,4,-3, -3,4,-3,
                -3,0,3, 3,0,3, 3,4,3, -3,4,3};
        for (int resolution : new int[]{128, 256, 512}) {
            shadows.setSettings(settings(resolution));
            terrain = boxVertices(room);
            object = null;
            setPair(left, right);
            assertTrue(lastFrameRefreshed, "new settings redraw the cached terrain");
            receiver.bind();
            // Every surface in an empty convex room sees both sources. Include grazing
            // angles and cube-face transitions; receivers are also present in the depth map.
            for (int axis = 0; axis < 3; axis++) for (int side = 0; side < 2; side++) {
                Vector3f normal = new Vector3f().setComponent(axis, side == 0 ? 1 : -1);
                receiver.setVec3("sampleNormal", normal);
                for (int a = 0; a <= 16; a++) for (int b = 0; b <= 16; b++) {
                    Vector3f point = new Vector3f();
                    point.setComponent(axis, axis == 1 ? side * 4 : (side == 0 ? -3 : 3));
                    int u = (axis + 1) % 3, v = (axis + 2) % 3;
                    point.setComponent(u, u == 1 ? .3f + a * 3.4f / 16 : -2.7f + a * 5.4f / 16);
                    point.setComponent(v, v == 1 ? .3f + b * 3.4f / 16 : -2.7f + b * 5.4f / 16);
                    Vector3f visibility = sample(point, 2);
                    assertEquals(1f, visibility.x, .01f, "left light at " + point + " resolution " + resolution);
                    assertEquals(1f, visibility.y, .01f, "right light at " + point + " resolution " + resolution);
                }
            }
        }
    }

    @Test
    void reflectedLightFillsDirectShadowsButDoesNotCrossWallsOrSourceSlots() {
        renderObject(0);
        setLights(true, false, false);
        Vector3f point = new Vector3f(1.5f, 0, 1.5f);
        assertColor(new Vector3f(), sample(point, false), "object blocks direct light");
        int size = MasonLights.INDIRECT_SIZE;
        indirect = MasonLights.Indirect.create(PointLightGlsl.MAX_LIGHTS);
        assertTrue(indirect.check(0, LEFT.x, LEFT.y, LEFT.z, 1), "a new slot asks for its cells");
        int ox = indirect.originX(), oy = indirect.originY(), oz = indirect.originZ();
        assertEquals((int) Math.floor(LEFT.x) - 11, ox);
        assertEquals((int) Math.floor(LEFT.y) - 11, oy);
        assertEquals((int) Math.floor(LEFT.z) - 11, oz);
        byte[] cells = new byte[MasonLights.INDIRECT_CELLS];
        for (int z = 0; z < size; z++) for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) {
            int wx = ox + x, wy = oy + y, wz = oz + z;
            // Conservative voxelization of the box, plus the floor it stands on.
            boolean solid = wy < 0 || (wx >= -1 && wx <= 0 && wz >= -1 && wz <= 0 && wy < 2);
            cells[(z * size + y) * size + x] = solid ? MasonLights.CELL_SOLID : MasonLights.CELL_OPEN;
        }
        assertTrue(indirect.submit(0, cells, RADIUS));
        // The last slot's source sees nothing to reflect off: its volume is dark.
        assertTrue(indirect.check(LAST_SLOT, RIGHT.x, RIGHT.y, RIGHT.z, 1));
        assertTrue(indirect.submit(LAST_SLOT, new byte[MasonLights.INDIRECT_CELLS], RADIUS));
        indirect.bind(MasonLights.INDIRECT_UNIT);
        block.setFlags(true, true);
        Vector3f fill = sample(point, false);
        assertTrue(fill.x > .0001f, "warm bounce reaches the direct shadow around the corner");
        assertTrue(fill.x < .1f, "reflected light stays dim");
        assertTrue(fill.x > fill.y && fill.y > fill.z, "bounce retains its source's warm color");

        setLights(false, true, false);
        Vector3f rightOnly = sample(point, false);
        block.setFlags(true, false);
        assertColor(rightOnly, sample(point, false), "slot zero's bounce cannot leak into the other light");

        // An unbroken wall must stop both seeding and propagation into its far side.
        assertTrue(indirect.check(0, LEFT.x, LEFT.y, LEFT.z, 2), "a new world revision asks for the cells again");
        for (int z = 0; z < size; z++) for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) {
            boolean wall = ox + x == 0;
            cells[(z * size + y) * size + x] = wall ? MasonLights.CELL_SOLID : MasonLights.CELL_OPEN;
        }
        assertTrue(indirect.submit(0, cells, RADIUS), "changed cells rebuild the volume");
        indirect.bind(MasonLights.INDIRECT_UNIT);
        setLights(true, false, false);
        block.setFlags(true, true);
        assertColor(new Vector3f(), sample(point, false), "no indirect light through a sealed wall");
    }

    @Test
    void lowTorchShadowDirectionsAgreeWithGeometricOcclusion() {
        Vector3f[][] placements = {
                {new Vector3f(-1.5f, .6f, -1.5f), new Vector3f(1.5f, .6f, -1.5f)},
                {new Vector3f(-1.5f, .6f, 0), new Vector3f(1.5f, .6f, 0)},
                {new Vector3f(-.7f, .68f, -1.5f), new Vector3f(1.5f, 2.68f, .3f)}
        };
        int checked = 0;
        for (Vector3f[] lights : placements) {
            renderObject(0, lights[0], lights[1]);
            receiver.bind();
            for (int x = -12; x <= 12; x++) {
                for (int z = -12; z <= 12; z++) {
                    Vector3f point = new Vector3f(x * .25f, 0, z * .25f);
                    if (Math.abs(point.x) < .55f && Math.abs(point.z) < .55f) continue;
                    Vector3f visibility = sample(point, 2);
                    for (int source = 0; source < 2; source++) {
                        boolean blocked = blockedByBox(lights[source], point);
                        // Skip silhouette-edge samples where the finite texel footprint and
                        // hardware PCF intentionally mix lit and blocked rays.
                        boolean stable = true;
                        for (float dx : new float[]{-.18f, 0, .18f}) {
                            for (float dz : new float[]{-.18f, 0, .18f}) {
                                stable &= blocked == blockedByBox(lights[source], new Vector3f(point).add(dx, 0, dz));
                            }
                        }
                        if (!stable) continue;
                        assertEquals(blocked ? 0f : 1f, visibility.get(source), .05f,
                                "torch " + lights[source] + " floor point " + point);
                        checked++;
                    }
                }
            }
        }
        assertTrue(checked > 2000, "cover stable lit and shadowed regions across all placements");
    }

    @Test
    void solidSideAndTopFacesBlockSourcesOnTheOtherSide() {
        Vector3f left = new Vector3f(-1.5f, .6f, 0);
        Vector3f right = new Vector3f(1.5f, .6f, 0);
        renderObject(0, left, right);
        receiver.bind();
        Vector3f[] points = {new Vector3f(-.45f, .8f, 0), new Vector3f(.45f, .8f, 0),
                new Vector3f(0, .8f, -.45f), new Vector3f(0, .8f, .45f), new Vector3f(0, 1.6f, 0)};
        Vector3f[] normals = {new Vector3f(-1, 0, 0), new Vector3f(1, 0, 0),
                new Vector3f(0, 0, -1), new Vector3f(0, 0, 1), new Vector3f(0, 1, 0)};
        for (int face = 0; face < points.length; face++) {
            receiver.setVec3("sampleNormal", normals[face]);
            Vector3f visibility = sample(points[face], 2);
            assertEquals(blockedByBox(left, points[face]) ? 0f : 1f, visibility.x, .05f, "left torch, face " + face);
            assertEquals(blockedByBox(right, points[face]) ? 0f : 1f, visibility.y, .05f, "right torch, face " + face);
        }
    }

    @Test
    void directLightDoesNotInventDiffuseFillOnBackFacingSurfaces() {
        block.setFlags(false, false);
        lightCount = 1;
        positions[0] = new Vector3f(LEFT);
        colors[0] = new Vector3f(WHITE);
        frame();
        receiver.bind();
        Vector3f towardLight = new Vector3f(LEFT).sub(OPEN).normalize();
        receiver.setVec3("sampleNormal", towardLight);
        float facing = sample(OPEN, false).x;
        receiver.setVec3("sampleNormal", new Vector3f(towardLight).negate());
        assertEquals(0f, sample(OPEN, false).x / facing, .00001f, "back-facing direct light");
        receiver.setVec3("sampleNormal", new Vector3f(towardLight).cross(0, 1, 0).normalize());
        assertEquals(0f, sample(OPEN, false).x / facing, .00001f, "grazing-angle direct light");
    }

    private static boolean blockedByBox(Vector3f light, Vector3f point) {
        float entry = 0f, exit = 1f;
        for (int axis = 0; axis < 3; axis++) {
            float min = axis == 1 ? 0 : -.45f;
            float max = axis == 1 ? 1.6f : .45f;
            float origin = light.get(axis), direction = point.get(axis) - origin;
            if (Math.abs(direction) < 1e-6f) {
                if (origin < min || origin > max) return false;
                continue;
            }
            float a = (min - origin) / direction, b = (max - origin) / direction;
            entry = Math.max(entry, Math.min(a, b));
            exit = Math.min(exit, Math.max(a, b));
            if (entry > exit) return false;
        }
        return entry < .9999f && exit > 0;
    }

    @Test
    void clusteredLightsApproachTheCeilingWithoutFlatteningShadowContrast() {
        block.setFlags(false, false);
        for (int i = 0; i < PointLightGlsl.MAX_LIGHTS; i++) {
            positions[i] = new Vector3f(LEFT);
            colors[i] = new Vector3f(4);
        }
        lightCount = 0;
        frame();
        assertColor(BASE, sample(OPEN, true), "no lights preserve the base lighting");
        Vector3f previous = new Vector3f(BASE);
        for (int count : new int[]{1, 2, 3, PointLightGlsl.MAX_LIGHTS}) {
            lightCount = count;
            frame();
            Vector3f current = sample(OPEN, true);
            for (int channel = 0; channel < 3; channel++) {
                assertTrue(current.get(channel) > previous.get(channel) + .0001f,
                        "losing one of " + count + " overlapping sources must still affect brightness");
                assertTrue(current.get(channel) <= ALBEDO.get(channel) * .95f + .00001f);
            }
            previous.set(current);
        }
        Vector3f brightSun = new Vector3f(.9f, .8f, .5f);
        receiver.bind();
        receiver.setVec3("baseLight", brightSun);
        assertColor(brightSun, sample(OPEN, true), "torches cannot darken existing brighter sunlight");
    }

    @Test
    void sunlightAndTorchShadowsStayIndependent() {
        setLights(true, true, false);
        block.setFlags(false, false);
        Vector3f night = sample(OPEN, false);
        receiver.bind();
        receiver.setFloat("ambient", 1);
        assertColor(new Vector3f(), sample(OPEN, false), "direct noon sunlight suppresses torch boost");
        assertColor(BASE, sample(OPEN, true), "torch suppression preserves existing sunlight");
        receiver.setFloat("sunVisibility", 0);
        assertColor(night, sample(OPEN, false), "torches can fill a sun shadow at noon");
        receiver.setFloat("sunVisibility", .25f);
        assertColor(new Vector3f(night).mul(.75f), sample(OPEN, false), "smooth partial sun-shadow fill");
        receiver.setFloat("sunVisibility", 1);
        receiver.setFloat("skyExposure", 0);
        assertColor(night, sample(OPEN, false), "caves receive torchlight regardless of time of day");
    }

    /**
     * The two sources in the first and the last slot (also exercising the last shadow / bounce slot), lit or dark;
     * {@code reverse} swaps their slots. Distinct colors expose cross-source shadow/slot errors.
     */
    private void setLights(boolean left, boolean right, boolean reverse) {
        place(reverse ? RIGHT : LEFT, reverse ? LEFT : RIGHT);
        colors[reverse ? LAST_SLOT : 0] = left ? new Vector3f(WARM) : new Vector3f();
        colors[reverse ? 0 : LAST_SLOT] = right ? new Vector3f(COOL) : new Vector3f();
        frame();
    }

    /** White sources at {@code first} (slot 0) and {@code last} (the last slot). */
    private void setPair(Vector3f first, Vector3f last) {
        place(first, last);
        frame();
    }

    /**
     * A full list: {@code first} in slot 0, {@code last} in the last slot, both white; the slots between hold dark
     * lights parked out of the scene's reach.
     */
    private void place(Vector3f first, Vector3f last) {
        lightCount = PointLightGlsl.MAX_LIGHTS;
        for (int i = 0; i < lightCount; i++) {
            positions[i] = new Vector3f(0, 40 + 2 * i, 0);
            colors[i] = new Vector3f();
        }
        positions[0] = new Vector3f(first);
        positions[LAST_SLOT] = new Vector3f(last);
        colors[0] = new Vector3f(WHITE);
        colors[LAST_SLOT] = new Vector3f(WHITE);
    }

    /**
     * One frame: plans the lights' shadows, draws the static scene into the cached terrain of refreshing lights and
     * the moving object onto every face's live copy, and publishes the same list (slot = index).
     */
    private void frame() {
        lastFrameRefreshed = false;
        if (lightCount > 0) {
            float[] render = new float[lightCount * 3];
            for (int i = 0; i < lightCount; i++) {
                render[i * 3] = positions[i].x;
                render[i * 3 + 1] = positions[i].y;
                render[i * 3 + 2] = positions[i].z;
            }
            shadows.clearCubes();
            shadows.clearCasters();
            shadows.plan(0, 0, 0, render, lightCount);
            shadows.begin();
            try {
                for (int i = 0; i < lightCount; i++) {
                    for (int face = 0; face < MasonLights.SHADOW_FACES; face++) {
                        MasonLights.View plan = shadows.view(i, face);
                        Matrix4f viewProjection = new Matrix4f().set(plan.viewProjection());
                        assertEquals(i * MasonLights.SHADOW_FACES + face, plan.layer());
                        if (plan.refresh()) {
                            lastFrameRefreshed = true;
                            shadows.terrain(i, face);
                            if (terrain != null) drawBox(terrain, viewProjection);
                        }
                        shadows.casters(i, face);
                        if (object != null) drawBox(object, viewProjection);
                    }
                }
            } finally {
                shadows.end(MasonLights.POINT_SHADOW_UNIT);
            }
        }
        block.clearLights();
        for (int i = 0; i < lightCount; i++) {
            Vector3f p = positions[i], c = colors[i];
            // Peak 1 and a flat flicker (floor 1): the block carries exactly the color.
            block.addLight(p.x, p.y, p.z, c.x, c.y, c.z, 1f, 1f, 1f, 0f, false);
        }
        block.publish(0, 0, 0, RADIUS, SOFT_CAP, NIGHT_AMBIENT, DAY_AMBIENT);
        for (int i = 0; i < lightCount; i++) assertEquals(i, block.slot(i), "a near light's slot is its index");
    }

    private Vector3f sample(Vector3f position, boolean composite) {
        return sample(position, composite ? 1 : 0);
    }

    private Vector3f sample(Vector3f position, int mode) {
        glBindFramebuffer(GL_FRAMEBUFFER, colorFbo);
        glViewport(0, 0, 1, 1);
        glDisable(GL_DEPTH_TEST);
        receiver.bind();
        receiver.setVec3("samplePosition", position);
        receiver.setInt("composite", mode);
        glDrawArrays(GL_TRIANGLES, 0, 3);
        float[] pixel = new float[4];
        glReadPixels(0, 0, 1, 1, GL_RGBA, GL_FLOAT, pixel);
        return new Vector3f(pixel[0], pixel[1], pixel[2]);
    }

    private void renderObject(float offsetX) {
        renderObject(offsetX, LEFT, RIGHT);
    }

    /** One world-space box, drawn unchanged from both lights' perspectives as the frame's moving caster. */
    private void renderObject(float offsetX, Vector3f left, Vector3f right) {
        float[] corners = {-.45f, 0, -.45f, .45f, 0, -.45f, .45f, 1.6f, -.45f, -.45f, 1.6f, -.45f,
                -.45f, 0, .45f, .45f, 0, .45f, .45f, 1.6f, .45f, -.45f, 1.6f, .45f};
        for (int i = 0; i < corners.length; i += 3) corners[i] += offsetX;
        object = boxVertices(corners);
        Vector3f[] keepColors = colors.clone();
        boolean samePair = lightCount == PointLightGlsl.MAX_LIGHTS && left.equals(positions[0])
                && right.equals(positions[LAST_SLOT]);
        place(left, right);
        if (samePair) System.arraycopy(keepColors, 0, colors, 0, colors.length);
        frame();
    }

    private static float[] boxVertices(float[] corners) {
        float[] vertices = new float[BOX_INDICES.length * 3];
        for (int i = 0; i < BOX_INDICES.length; i++) {
            for (int axis = 0; axis < 3; axis++) vertices[i * 3 + axis] = corners[BOX_INDICES[i] * 3 + axis];
        }
        return vertices;
    }

    /** Draws a box into the bound depth layer with the production caster shader (the pass sets the caster bias). */
    private void drawBox(float[] vertices, Matrix4f viewProjection) {
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        glBufferData(GL_ARRAY_BUFFER, vertices, GL_STREAM_DRAW);
        glEnable(GL_DEPTH_TEST);
        glDepthMask(true);
        caster.bind();
        caster.setUniform("u_lightViewProj", viewProjection);
        glDrawArrays(GL_TRIANGLES, 0, BOX_INDICES.length);
    }

    private static void assertColor(Vector3f expected, Vector3f actual, String message) {
        for (int channel = 0; channel < 3; channel++) {
            assertEquals(expected.get(channel), actual.get(channel), .00002f, message + " channel " + channel);
        }
    }
}
