package com.stonebreak.rendering.models.entities;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.rendering.model.draw.ModelAppearance;
import com.openmason.engine.rig.CendaRig;
import com.openmason.engine.rig.JointPalette;
import com.stonebreak.mobs.sbe.BodyMounts;
import com.stonebreak.player.appearance.AppearanceMounts;
import com.stonebreak.player.appearance.CosmeticCatalog;
import com.stonebreak.player.appearance.PlayerAppearance;
import com.stonebreak.mobs.sbe.AnimState;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33.*;

/**
 * Opt-in look at a player clip through the GAME's renderer (2026-11-30: the editor's preview showed dark streaks
 * behind the shoulders in the chop's overhead frames that Blender did not; "you can use the test harness to see
 * it"). Poses the shipped {@code SB_Player.sbe} at named-clip times the way the battle stage does
 * ({@link PlayerFigureRenderer#renderStagedPose}: {@link SbePoseSolver} on the clip, garments in the same palette with
 * the worn garments' covered skin hidden), draws the body with {@link SbeEntityRenderer} and the outfit with
 * {@link GarmentRenderer} into an offscreen buffer, and writes one PNG per outfit, view and time.
 *
 * <pre>
 *   -Dstonebreak.figure.gl=true                      opt in (needs a display; the window stays hidden)
 *   -Dstonebreak.figure.clip=attacking_tool2         the SBE state (clip) to pose
 *   -Dstonebreak.figure.times=0.30,0.333,0.367       seconds into the clip
 *   -Dstonebreak.figure.out=target/figure-shots      PNG folder
 * </pre>
 * Views: {@code back} (behind the right shoulder, the editor capture's angle) and {@code full}; outfits:
 * {@code dressed} (the default look), {@code nojacket}, {@code bare}.
 */
class PlayerClipFigureGlTest {

    private static final int W = 900, H = 700;

    /** A camera on the editor's orbit convention: eye = target + (sin yaw cos pitch, sin pitch, cos yaw cos pitch) d. */
    private record View(String name, Vector3f target, float yaw, float pitch, float distance) {
        Matrix4f matrix() {
            double y = Math.toRadians(yaw), p = Math.toRadians(pitch);
            Vector3f eye = new Vector3f((float) (Math.sin(y) * Math.cos(p)), (float) Math.sin(p),
                    (float) (Math.cos(y) * Math.cos(p))).mul(distance).add(target);
            return new Matrix4f().lookAt(eye, target, new Vector3f(0, 1, 0));
        }
    }

    private record Outfit(String name, BodyMounts mounts) {}

    @Test
    void renderClipFrames() throws Exception {
        assumeTrue(Boolean.getBoolean("stonebreak.figure.gl"), "opt in with -Dstonebreak.figure.gl=true");
        assumeTrue(CendaRig.isAvailable(), () -> "native rig: " + CendaRig.unavailableReason());
        String clip = System.getProperty("stonebreak.figure.clip", "attacking_tool2");
        List<Float> times = new ArrayList<>();
        for (String s : System.getProperty("stonebreak.figure.times", "0.30,0.333,0.367").split(",")) {
            times.add(Float.parseFloat(s.trim()));
        }
        Path out = Path.of(System.getProperty("stonebreak.figure.out", "target/figure-shots"));
        Files.createDirectories(out);

        List<View> views = List.of(
                new View("back", new Vector3f(0f, 1.43f, -0.03f), 16.7f, 24f, 0.62f),
                new View("full", new Vector3f(0f, 1.05f, 0f), 200f, 8f, 2.6f));
        BodyMounts dressed = new BodyMounts();
        AppearanceMounts.apply(PlayerAppearance.defaults(), dressed);
        BodyMounts open = new BodyMounts();
        AppearanceMounts.apply(PlayerAppearance.defaults().withItem("jacket", CosmeticCatalog.NONE), open);
        List<Outfit> outfits = List.of(new Outfit("dressed", dressed), new Outfit("nojacket", open),
                new Outfit("bare", null));

        assertTrue(glfwInit(), "GLFW display unavailable");
        glfwDefaultWindowHints();
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3);
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
        glfwWindowHint(GLFW_OPENGL_FORWARD_COMPAT, GLFW_TRUE);
        long window = glfwCreateWindow(16, 16, "player clip figure", 0, 0);
        assertNotEquals(0, window);
        SbeEntityRenderer renderer = new SbeEntityRenderer();
        int fbo = 0, color = 0, depth = 0;
        try {
            glfwMakeContextCurrent(window);
            GL.createCapabilities();
            color = glGenTextures();
            glBindTexture(GL_TEXTURE_2D, color);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, W, H, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
            glBindTexture(GL_TEXTURE_2D, 0);
            depth = glGenRenderbuffers();
            glBindRenderbuffer(GL_RENDERBUFFER, depth);
            glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT24, W, H);
            fbo = glGenFramebuffers();
            glBindFramebuffer(GL_FRAMEBUFFER, fbo);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, color, 0);
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, depth);
            assertEquals(GL_FRAMEBUFFER_COMPLETE, glCheckFramebufferStatus(GL_FRAMEBUFFER));
            renderer.initialize();
            GarmentRenderer garments = new GarmentRenderer(renderer);

            EntityAsset asset = com.stonebreak.player.PlayerCharacter.get().asset();
            assertNotNull(asset, "the shipped SB_Player.sbe");
            EntityGeometry geometry = asset.geometryFor(EntityAsset.DEFAULT_VARIANT);
            Matrix4f base = SbePoseSolver.baseMatrix(new Vector3f(), 0f, new Vector3f(1f));
            Matrix4f projection = new Matrix4f().perspective((float) Math.toRadians(45), (float) W / H, 0.02f, 100f);
            Vector4f tint = new Vector4f(0.8f, 0.7f, 0.6f, 1f);
            int written = 0;
            for (float t : times) {
                JointPalette palette = SbePoseSolver.pose(geometry, asset, AnimState.single(clip, t), new Matrix4f(),
                        0f, 0f, null, new JointPalette());
                for (Outfit o : outfits) {
                    ModelAppearance appearance = new ModelAppearance()
                            .setHiddenGroups(o.mounts() != null ? o.mounts().hiddenGroups() : Set.of());
                    PosedPlayerBody body = new PosedPlayerBody(asset, palette, base, appearance, o.mounts());
                    for (View v : views) {
                        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
                        glViewport(0, 0, W, H);
                        glClearColor(0.16f, 0.17f, 0.20f, 1f);
                        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
                        glEnable(GL_DEPTH_TEST);
                        Matrix4f view = v.matrix();
                        renderer.renderPosed(asset, EntityAsset.DEFAULT_VARIANT, palette, base, view, projection,
                                null, null, appearance);
                        if (o.mounts() != null) garments.render(body, tint, view, projection, null, null);
                        assertEquals(GL_NO_ERROR, glGetError());
                        Path file = out.resolve(String.format(java.util.Locale.ROOT, "%s_%s_%s_%.3f.png", clip,
                                o.name(), v.name(), t));
                        write(file);
                        written++;
                    }
                }
            }
            System.out.println("[figure] " + written + " frames in " + out.toAbsolutePath());
        } finally {
            renderer.cleanup();
            if (fbo != 0) glDeleteFramebuffers(fbo);
            if (depth != 0) glDeleteRenderbuffers(depth);
            if (color != 0) glDeleteTextures(color);
            GL.setCapabilities(null);
            glfwDestroyWindow(window);
            glfwTerminate();
        }
    }

    private static void write(Path file) throws Exception {
        ByteBuffer px = BufferUtils.createByteBuffer(W * H * 4);
        glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, px);
        BufferedImage image = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                int i = ((H - 1 - y) * W + x) * 4;
                image.setRGB(x, y, ((px.get(i) & 255) << 16) | ((px.get(i + 1) & 255) << 8) | (px.get(i + 2) & 255));
            }
        }
        ImageIO.write(image, "png", file.toFile());
    }
}
