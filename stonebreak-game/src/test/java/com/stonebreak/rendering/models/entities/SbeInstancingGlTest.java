package com.stonebreak.rendering.models.entities;

import com.openmason.engine.rig.RigClip;
import com.openmason.engine.anim.AnimClipDocument;
import com.openmason.engine.platform.window.DisplayBackend;
import com.openmason.engine.platform.window.Window;
import com.openmason.engine.platform.window.WindowSpec;
import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.rendering.lighting.MasonLights;
import com.openmason.engine.rendering.shadow.ShadowCascade;
import com.openmason.engine.rig.CendaRig;
import com.openmason.engine.voxel.terrain.ShadowPass;
import com.stonebreak.mobs.sbe.AnimState;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.lwjgl.opengl.GL30.*;

/**
 * Real GL, offscreen (opt in with {@code -Dstonebreak.lighting.gl=true}): blocks drawn together
 * ({@link SbeEntityRenderer#renderInstances}) show, pixel for pixel, what the same blocks drawn one by one show - posed
 * at different clip times, turned, glowing, two materials, and again from their kept poses.
 */
class SbeInstancingGlTest {

    private static final int SIZE = 128;

    /** A box of two parts, red and green; the clip "open" turns the second part. */
    private static EntityAsset asset() {
        List<Float> vertices = new ArrayList<>();
        List<Integer> indices = new ArrayList<>(), faces = new ArrayList<>();
        int[] quads = {0, 1, 3, 2, 4, 6, 7, 5, 0, 4, 5, 1, 2, 3, 7, 6, 0, 2, 6, 4, 1, 5, 7, 3}, tri = {0, 1, 2, 0, 2, 3};
        for (int part = 0; part < 2; part++) {
            for (int c = 0; c < 8; c++) {
                vertices.addAll(List.of((c & 1) - 0.5f, ((c >> 1) & 1) * 0.5f + part * 0.5f - 0.5f, ((c >> 2) & 1) - 0.5f));
            }
            for (int i = 0; i < 36; i++) indices.add(part * 8 + quads[i / 6 * 4 + tri[i % 6]]);
            for (int t = 0; t < 12; t++) faces.add(part);
        }
        EntityGeometry g = ModelInCode.load("""
                "mesh": {"vertices": %s, "indices": %s, "triangleToFaceId": %s},
                "faceTextures": {"mappings": [{"faceId": 0, "materialId": 1}, {"faceId": 1, "materialId": 2}],
                    "materials": [{"materialId": 1, "name": "red", "baseColor": [0.78, 0.24, 0.24, 1]},
                                  {"materialId": 2, "name": "green", "baseColor": [0.24, 0.78, 0.24, 1]}]},
                "parts": [{"id": "b", "name": "body", "vertexStart": 0, "vertexCount": 8, "faceStart": 0, "faceCount": 1},
                          {"id": "l", "name": "lid", "vertexStart": 8, "vertexCount": 8, "faceStart": 1, "faceCount": 1}]
                """.formatted(vertices, indices, faces));
        AnimClipDocument open = ModelInCode.clip(false);
        open.setTrack(ModelInCode.track("l", "lid", ModelInCode.key(0f, new Vector3f(), new Vector3f()),
                ModelInCode.key(1f, new Vector3f(0, 0.3f, 0), new Vector3f(40, 0, 0))));
        return new EntityAsset("test:instances", Map.of(EntityAsset.DEFAULT_VARIANT, g), Map.of("open", RigClip.of(open)));
    }

    private record Block(Matrix4f base, String state, float time, float glow) {
    }

    @Test
    void blocksDrawnTogetherLookLikeBlocksDrawnAlone() {
        assumeTrue(Boolean.getBoolean("stonebreak.lighting.gl"), "opt in with -Dstonebreak.lighting.gl=true");
        assumeTrue(CendaRig.isAvailable(), "native rig unavailable");
        DisplayBackend.initializeHeadless();
        Window window = new Window(new WindowSpec("SBE instancing test", SIZE, SIZE).forwardCompatible().hidden());
        window.create();
        SbeEntityRenderer renderer = new SbeEntityRenderer();
        try {
            glViewport(0, 0, SIZE, SIZE);
            renderer.initialize();
            EntityAsset asset = asset();
            Matrix4f view = new Matrix4f().lookAt(0, 3, 6, 0, 0, 0, 0, 1, 0);
            Matrix4f projection = new Matrix4f().perspective((float) Math.toRadians(60), 1f, 0.1f, 100f);
            Vector3d eye = new Vector3d(0, 3, 6);

            // Enough of them to outgrow the first palette buffer, and overlapping, so depth matters too.
            List<Block> blocks = new ArrayList<>();
            for (int i = 0; i < 200; i++) {
                blocks.add(new Block(new Matrix4f().translation(i % 7 - 3f, (i % 3) * 0.4f, i % 5 - 3f).rotateY(i * 0.7f),
                        i % 4 == 0 ? "" : "open", (i % 11) * 0.12f, i % 6 == 0 ? 0.55f : 0f));
            }
            clear();
            for (Block b : blocks) {
                renderer.setSelfGlow(b.glow());
                renderer.render(asset, EntityAsset.DEFAULT_VARIANT, AnimState.single(b.state(), b.time()), b.base(),
                        view, projection, null, eye, 0f, 0f);
            }
            renderer.setSelfGlow(0f);
            byte[] alone = pixels();

            List<SbeEntityRenderer.Instance> together = new ArrayList<>();
            for (Block b : blocks) {
                together.add(new SbeEntityRenderer.Instance(AnimState.single(b.state(), b.time()), b.base(), b.glow(), true));
            }
            for (int again = 0; again < 2; again++) { // posed, then from the kept poses
                clear();
                renderer.renderInstances(asset, together, view, projection, eye);
                assertArrayEquals(alone, pixels());
            }
            int drawn = 0;
            for (int i = 3; i < alone.length; i += 4) if (alone[i] != 0) drawn++;
            assertTrue(drawn > SIZE * SIZE / 5, "the blocks fill a good part of the picture: " + drawn);

            // Their shadows: the engine draws the same blocks into its map, in a call or two.
            Vector4f white = new Vector4f(1);
            clear();
            for (Block b : blocks) {
                renderer.renderColored(asset, EntityAsset.DEFAULT_VARIANT, AnimState.single(b.state(), b.time()), b.base(),
                        view, projection, white, 0f, 0f);
            }
            float[] flat = new float[SIZE * SIZE];
            glReadPixels(0, 0, SIZE, SIZE, GL_DEPTH_COMPONENT, GL_FLOAT, flat);
            try (ShadowPass pass = ShadowPass.create(1)) {
                pass.setSun(SIZE, 1, 0f, 0f);
                ShadowCascade cascade = new ShadowCascade();
                cascade.lightViewProjRender.set(projection).mul(view);
                pass.clearCasters();
                for (Block b : blocks) {
                    Vector3f at = b.base().getTranslation(new Vector3f());
                    pass.addCaster(at.x, at.y, at.z, 2f, -1f, ShadowPass.SUN);
                }
                pass.planSun(new ShadowCascade[] {cascade}, new boolean[] {true});
                int seen = 0;
                for (int c = pass.wanted(); c >= 0; c = pass.wanted(), seen++) {
                    // Every other one from the pose the picture above kept.
                    Block b = blocks.get(c);
                    renderer.cast(pass, c, asset, c % 2 == 0 ? together.get(c)
                            : new SbeEntityRenderer.Instance(AnimState.single(b.state(), b.time()), b.base(), 0f, false));
                }
                assertEquals(blocks.size(), seen);
                pass.drawSun(null, 0);
                pass.bindSun(5);
                glActiveTexture(GL_TEXTURE5);
                float[] shadow = new float[SIZE * SIZE];
                glGetTexImage(GL_TEXTURE_2D_ARRAY, 0, GL_DEPTH_COMPONENT, GL_FLOAT, shadow);
                glActiveTexture(GL_TEXTURE0);
                int other = 0;
                for (int i = 0; i < flat.length; i++) if (Math.abs(flat[i] - shadow[i]) > 1e-5f) other++;
                assertTrue(other <= SIZE * SIZE / 500, "texels of another depth: " + other);
                assertEquals(1, pass.stats().draws()[0], "one model, one call");
            }
            assertEquals(GL_NO_ERROR, glGetError());
        } finally {
            renderer.cleanup();
            MasonLights.Block.shared().close(); // the process-wide light block must not outlive this context
            GL.setCapabilities(null);
            window.destroy();
            DisplayBackend.terminate();
        }
    }

    private static void clear() {
        glClearColor(0, 0, 0, 0);
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
    }

    private static byte[] pixels() {
        ByteBuffer px = BufferUtils.createByteBuffer(SIZE * SIZE * 4);
        glReadPixels(0, 0, SIZE, SIZE, GL_RGBA, GL_UNSIGNED_BYTE, px);
        byte[] out = new byte[px.remaining()];
        px.get(out);
        return out;
    }
}
