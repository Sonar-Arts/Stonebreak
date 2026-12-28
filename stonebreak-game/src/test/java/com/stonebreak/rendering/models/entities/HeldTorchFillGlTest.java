package com.stonebreak.rendering.models.entities;

import com.openmason.engine.rendering.lighting.MasonLights;
import com.openmason.engine.rig.CendaRig;
import com.stonebreak.core.Game;
import com.stonebreak.rendering.lighting.DynamicLights;
import com.stonebreak.rendering.lighting.TorchLight;
import com.stonebreak.world.TimeOfDay;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL30.*;

/**
 * Real GL, offscreen (opt in with {@code -Dstonebreak.lighting.gl=true}): what a held torch does to the body holding it
 * ({@link SbeEntityRenderer#withTorchFill}). At night the side the viewer sees is lit, warmly, though no light faces it;
 * the next draw is dark again; by day the torch adds nothing.
 */
class HeldTorchFillGlTest {

    private static final int SIZE = 32;
    private static final float[] WHITE = {1f, 1f, 1f, 1f};

    @Test
    void aHeldTorchLightsItsHolderAtNightOnly() {
        assumeTrue(Boolean.getBoolean("stonebreak.lighting.gl"), "opt in with -Dstonebreak.lighting.gl=true");
        assumeTrue(CendaRig.isAvailable(), "native rig unavailable");
        glfwInitHint(GLFW_PLATFORM, GLFW_PLATFORM_NULL);
        assertTrue(glfwInit());
        glfwDefaultWindowHints();
        glfwWindowHint(GLFW_CONTEXT_CREATION_API, GLFW_EGL_CONTEXT_API);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3);
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
        long window = glfwCreateWindow(SIZE, SIZE, "Held torch fill test", 0, 0);
        assertNotEquals(0, window);
        SbeEntityRenderer renderer = new SbeEntityRenderer();
        try {
            glfwMakeContextCurrent(window);
            GL.createCapabilities();
            glViewport(0, 0, SIZE, SIZE);
            glEnable(GL_DEPTH_TEST);
            renderer.initialize();
            DynamicLights.update(null, null, null, 0f); // no lights at all, published into this context's block

            int[] night, lit, after, day, litByDay;
            try (MockedStatic<Game> game = Mockito.mockStatic(Game.class)) {
                game.when(Game::getTimeOfDay).thenReturn(new TimeOfDay(TimeOfDay.MIDNIGHT));
                night = cube(renderer, 0f);
                lit = cube(renderer, TorchLight.HOLDER_FILL);
                after = cube(renderer, 0f);
                game.when(Game::getTimeOfDay).thenReturn(null); // full daylight
                day = cube(renderer, 0f);
                litByDay = cube(renderer, TorchLight.HOLDER_FILL);
            }
            assertTrue(lit[0] > night[0] + 40, "lit " + lit[0] + " over " + night[0]);
            assertTrue(lit[0] > lit[1] && lit[1] > lit[2], "a torch's colour");
            assertArrayEquals(night, after, "the fill ends with its draws");
            assertArrayEquals(day, litByDay, "daylight drowns it");
            assertEquals(GL_NO_ERROR, glGetError());
        } finally {
            renderer.cleanup();
            MasonLights.Block.shared().close(); // the process-wide light block must not outlive this context
            GL.setCapabilities(null);
            glfwDestroyWindow(window);
            glfwTerminate();
            glfwInitHint(GLFW_PLATFORM, GLFW_ANY_PLATFORM);
        }
    }

    /** The middle pixel (RGB) of a white cube seen face on. */
    private static int[] cube(SbeEntityRenderer renderer, float fill) {
        glClearColor(0, 0, 0, 0);
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
        Matrix4f view = new Matrix4f().lookAt(0, 0, 3, 0, 0, 0, 0, 1, 0);
        Matrix4f projection = new Matrix4f().perspective((float) Math.toRadians(40), 1f, 0.1f, 100f);
        Runnable draw = () -> renderer.renderCube(new Matrix4f(), WHITE, false, view, projection, null, new Vector3d(0, 0, 3));
        if (fill > 0f) renderer.withTorchFill(fill, draw);
        else draw.run();
        ByteBuffer px = BufferUtils.createByteBuffer(4);
        glReadPixels(SIZE / 2, SIZE / 2, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, px);
        return new int[] {px.get(0) & 255, px.get(1) & 255, px.get(2) & 255};
    }
}
