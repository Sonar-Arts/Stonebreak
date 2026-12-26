package com.stonebreak.rendering.models.entities;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityFace;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.entity.model.EntityPart;
import com.openmason.engine.entity.model.MaterialImage;
import com.openmason.engine.format.oma.AnimLayerMeta;
import com.openmason.engine.format.oma.ParsedAnimClip;
import com.openmason.engine.format.oma.ParsedMorphTrack;
import com.openmason.engine.format.omo.MaskPlan;
import com.openmason.engine.rendering.model.draw.ClipLayers;
import com.openmason.engine.rendering.model.draw.ModelAppearance;
import com.openmason.engine.rendering.model.draw.ModelPoseSolver;
import com.openmason.engine.rig.CendaRig;
import com.openmason.engine.rig.JointPalette;
import com.openmason.engine.rig.RigModel;
import com.openmason.engine.rig.RigMorphs;
import com.stonebreak.mobs.sbe.AnimState;
import com.stonebreak.player.appearance.CoveredSkin;
import com.openmason.engine.rendering.shadow.ShadowCascade;
import com.openmason.engine.voxel.terrain.ShadowPass;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL30.*;

/**
 * Real GL (opt in with {@code -Dstonebreak.lighting.gl=true}): the game's own entity shaders morph (OpenMason #171) and
 * mask (#172) like the engine's. Two squares at z = -2 (pixels 24 / 40 of a 64 px row): shape key "slide" moves the
 * right one by +1 (to 56), the left one is the skin of {@code covered_shirt}. Checked through the flat (shadow
 * caster) path with a body appearance, the named-clip path (a clip's OMANIM 1.3 morph track) and the lit textured
 * path under the UI preview rig.
 */
class SbeMorphMaskGlTest {

    private static final int SIZE = 64;

    private static EntityAsset asset() {
        float h = 0.15f;
        float[] v = {
                -0.5f - h, -h, -2, -0.5f + h, -h, -2, -0.5f + h, h, -2, -0.5f - h, h, -2,
                0.5f - h, -h, -2, 0.5f + h, -h, -2, 0.5f + h, h, -2, 0.5f - h, h, -2};
        int[] idx = {0, 1, 2, 0, 2, 3, 4, 5, 6, 4, 6, 7};
        List<EntityPart> parts = List.of(
                new EntityPart("m", "mover", null, new Vector3f(), new Vector3f(), new Vector3f(), new Vector3f(1),
                        List.of(new EntityFace(0, 1, 0, 6))),
                new EntityPart("r", "rider", null, new Vector3f(), new Vector3f(), new Vector3f(), new Vector3f(1),
                        List.of(new EntityFace(1, 1, 6, 6))));
        RigMorphs morphs = RigMorphs.create(8, List.of("slide"), null, new int[]{0, 4}, new int[]{4, 5, 6, 7},
                new float[]{1, 0, 0, 1, 0, 0, 1, 0, 0, 1, 0, 0}, null);
        MaskPlan mask = MaskPlan.create(idx, 8, new int[]{0, 0, 1, 1}, List.of(CoveredSkin.groupFor("shirt")),
                new int[]{0, 4}, new int[]{0, 1, 2, 3}, null);
        int[] partOf = EntityGeometry.partJointOfVertex(parts, idx, v);
        RigModel rig = RigModel.build(EntityGeometry.partSpecs(parts), List.of(), null, null, partOf, morphs);
        MaterialImage white = new MaterialImage(1, 1, new byte[]{-1, -1, -1, -1});
        EntityGeometry g = new EntityGeometry(v, new float[16], mask.indices(), parts, Map.of(1, white), -h,
                List.of(), rig, null, mask);
        ParsedAnimClip slide = new ParsedAnimClip("slide", 30f, 1f, false, List.of(), AnimLayerMeta.base(),
                List.of(new ParsedMorphTrack("slide", List.of(ParsedMorphTrack.Key.linear(0f, 0f),
                        ParsedMorphTrack.Key.linear(1f, 1f)))));
        return new EntityAsset("test:morph_mask", Map.of(EntityAsset.DEFAULT_VARIANT, g), Map.of("slide", slide));
    }

    @Test
    void theGameShadersMorphAndMask() {
        assumeTrue(Boolean.getBoolean("stonebreak.lighting.gl"), "opt in with -Dstonebreak.lighting.gl=true");
        assumeTrue(CendaRig.isAvailable() && MaskPlan.isAvailable(), "native rig / masks unavailable");
        assertTrue(glfwInit(), "GLFW display unavailable");
        glfwDefaultWindowHints();
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3);
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
        glfwWindowHint(GLFW_OPENGL_FORWARD_COMPAT, GLFW_TRUE);
        long window = glfwCreateWindow(16, 16, "SBE morph test", 0, 0);
        assertNotEquals(0, window);
        SbeEntityRenderer renderer = new SbeEntityRenderer();
        int fbo = 0, color = 0, depth = 0;
        try {
            glfwMakeContextCurrent(window);
            GL.createCapabilities();
            color = glGenTextures();
            glBindTexture(GL_TEXTURE_2D, color);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, SIZE, SIZE, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
            glBindTexture(GL_TEXTURE_2D, 0);
            depth = glGenRenderbuffers();
            glBindRenderbuffer(GL_RENDERBUFFER, depth);
            glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT24, SIZE, SIZE);
            fbo = glGenFramebuffers();
            glBindFramebuffer(GL_FRAMEBUFFER, fbo);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, color, 0);
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, depth);
            assertEquals(GL_FRAMEBUFFER_COMPLETE, glCheckFramebufferStatus(GL_FRAMEBUFFER));
            glViewport(0, 0, SIZE, SIZE);
            renderer.initialize();

            EntityAsset asset = asset();
            EntityGeometry g = asset.geometryFor(null);
            JointPalette rest = ModelPoseSolver.pose(g, ClipLayers.REST, new Matrix4f(), 0f, 0f, null,
                    new JointPalette());
            Matrix4f identity = new Matrix4f();
            Matrix4f projection = new Matrix4f().perspective((float) Math.toRadians(90), 1f, 0.1f, 100f);
            Vector4f red = new Vector4f(1, 0, 0, 1);

            int[] plain = flat(renderer, asset, rest, projection, red, null);
            assertTrue(plain[24] > 0 && plain[40] > 0 && plain[56] == 0, "both squares where authored");

            int[] slid = flat(renderer, asset, rest, projection, red, new ModelAppearance().setMorphWeights(new float[]{1f}));
            assertTrue(slid[24] > 0 && slid[40] == 0 && slid[56] > 0, "the body's weights slide the rider");

            int[] covered = flat(renderer, asset, rest, projection, red,
                    new ModelAppearance().setHiddenGroups(CoveredSkin.groupsFor(List.of("shirt"))));
            assertTrue(covered[24] == 0 && covered[40] > 0, "the covered skin is hidden");

            // Named clips: the state's clip keys the shape key (OMANIM 1.3 morph track).
            clear(fbo);
            renderer.renderColored(asset, EntityAsset.DEFAULT_VARIANT, AnimState.single("slide", 1f), identity,
                    identity, projection, red, 0f, 0f);
            int[] clip = row();
            assertTrue(clip[40] == 0 && clip[56] > 0, "the clip's morph track slides the rider");

            // The shadow casters: the same silhouettes, posed ahead or by the clip.
            try (ShadowPass pass = ShadowPass.create(1)) {
                pass.setSun(SIZE, 1, 0f, 0f);
                int[] cast = shadow(pass, projection, c -> renderer.castPosed(pass, c, asset, EntityAsset.DEFAULT_VARIANT,
                        rest, identity, new ModelAppearance().setMorphWeights(new float[]{1f})));
                assertTrue(cast[24] > 0 && cast[40] == 0 && cast[56] > 0, "the shadow slides with the rider");
                cast = shadow(pass, projection, c -> renderer.castPosed(pass, c, asset, EntityAsset.DEFAULT_VARIANT, rest,
                        identity, new ModelAppearance().setHiddenGroups(CoveredSkin.groupsFor(List.of("shirt")))));
                assertTrue(cast[24] == 0 && cast[40] > 0 && cast[56] == 0, "covered skin casts nothing");
                cast = shadow(pass, projection, c -> renderer.cast(pass, c, asset, EntityAsset.DEFAULT_VARIANT,
                        AnimState.single("slide", 1f), identity));
                assertTrue(cast[24] > 0 && cast[40] == 0 && cast[56] > 0, "the clip's morph track moves the shadow");
            }

            // Lit, textured (UI preview rig: no world lighting), posed with an appearance.
            boolean previous = renderer.setUiPreviewLighting(true);
            clear(fbo);
            renderer.renderPosed(asset, EntityAsset.DEFAULT_VARIANT, rest, identity, identity, projection, null, null,
                    new ModelAppearance().setMorphWeights(new float[]{1f})
                            .setHiddenGroups(List.of("covered_shirt")));
            renderer.setUiPreviewLighting(previous);
            int[] lit = row();
            assertTrue(lit[24] == 0 && lit[40] == 0 && lit[56] > 0, "lit: hidden skin + slid rider");
            assertEquals(GL_NO_ERROR, glGetError());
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

    private static int[] flat(SbeEntityRenderer renderer, EntityAsset asset, JointPalette posed, Matrix4f projection,
                              Vector4f color, ModelAppearance appearance) {
        clear(glGetInteger(GL_FRAMEBUFFER_BINDING));
        renderer.renderColoredPosed(asset, EntityAsset.DEFAULT_VARIANT, posed, new Matrix4f(), new Matrix4f(),
                projection, color, appearance);
        return row();
    }

    /** The middle row of a shadow map holding one caster: 1 where something is. */
    private static int[] shadow(ShadowPass pass, Matrix4f projection, java.util.function.IntConsumer models) {
        ShadowCascade cascade = new ShadowCascade();
        cascade.lightViewProjRender.set(projection);
        pass.clearCasters();
        pass.addCaster(0, 0, 0, 10f, -1f, ShadowPass.SUN);
        pass.planSun(new ShadowCascade[]{cascade}, new boolean[]{true});
        models.accept(pass.wanted());
        pass.drawSun(null, 0);
        pass.bindSun(5);
        float[] depth = new float[SIZE * SIZE];
        glActiveTexture(GL_TEXTURE5);
        glGetTexImage(GL_TEXTURE_2D_ARRAY, 0, GL_DEPTH_COMPONENT, GL_FLOAT, depth);
        glActiveTexture(GL_TEXTURE0);
        int[] out = new int[SIZE];
        for (int x = 0; x < SIZE; x++) out[x] = depth[SIZE / 2 * SIZE + x] < 1f ? 1 : 0;
        return out;
    }

    private static void clear(int fbo) {
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glClearColor(0, 0, 0, 0);
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
    }

    private static int[] row() {
        ByteBuffer px = BufferUtils.createByteBuffer(SIZE * SIZE * 4);
        glReadPixels(0, 0, SIZE, SIZE, GL_RGBA, GL_UNSIGNED_BYTE, px);
        int[] out = new int[SIZE];
        for (int x = 0; x < SIZE; x++) out[x] = px.get((SIZE / 2 * SIZE + x) * 4) & 0xFF;
        return out;
    }
}
