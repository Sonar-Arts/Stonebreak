package com.stonebreak.rendering.gameWorld.water;

import java.util.List;

import com.openmason.engine.rendering.CendaRender;
import com.openmason.engine.rendering.RenderOrigin;
import com.openmason.engine.rendering.frame.FrameGraph;
import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.openmason.engine.rendering.shaders.ShaderResourceLoader;
import com.openmason.engine.rendering.water.WaterFrame;
import com.openmason.engine.rendering.water.WaterShaderExtension;
import com.openmason.engine.rendering.water.WaterShaderSource;
import com.openmason.engine.voxel.mms.mmsCore.MmsQuadCodec;
import com.openmason.engine.voxel.mms.mmsCore.MmsRenderableHandle;
import com.openmason.engine.voxel.mms.mmsCore.MmsWaterShader;
import com.stonebreak.rendering.gameWorld.UnderwaterFog;
import com.stonebreak.rendering.gameWorld.regions.CubeDraw;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL30;

/**
 * Stonebreak's driver of the engine's water pass (OpenMason #124): the pass itself, its optics and its shaders are
 * the engine's ({@link CendaRender.Water}, {@code /shaders/water/water_surface.frag}, the voxel vertex stage
 * {@link MmsWaterShader}); this class supplies what is the game's - the look ({@link WaterLook}), the hooks into
 * this world's sky, fogs and lights ({@code shaders/world/water_host.glsl}) and the meshes to draw.
 *
 * <p>Water is shaded as ONE opaque layer from copies of the scene behind it: refracted and dimmed by its
 * thickness where the eye looks into it, mirrored (screen-space reflections, the sky, the sun's glitter) where it
 * looks across it. So every water mesh draws twice inside the pass: a depth round writes the nearest surface,
 * then the colour round shades exactly that layer. Side effect: the nearest water surface's depth stays in the
 * depth buffer, so passes drawn after this one are occluded by water in front of them, and anything that should
 * be seen THROUGH water (transparent drops, the crack overlay, particles under the surface) draws before it.
 *
 * <p>Invoked by {@code WorldRenderer} after transparent drops; above water it draws before the ice/glass pass
 * (which blends over it), underwater after it.
 */
public class WaterRenderer {

    /**
     * A FastLOD node's water-sheet mesh plus its crossfade opacity for this
     * frame (collected by {@code FastLodRenderPass} alongside the terrain
     * draw). Sheets render through this same shader as native water, so the
     * near/far water handover is seamless; the fade drives the same
     * screen-door dither the node's terrain mesh uses in the world shader.
     *
     * <p>With region batching active, only CROSSFADING sheets travel through
     * this record (they need a per-node {@code uLodFade}); fully-faded sheets
     * are bucketed into the {@code FastLodRegionBatcher}'s water regions and
     * draw as multidraws. Exactly one of {@code handle} (legacy per-node
     * mesh) / {@code regionHandle} (region-arena mesh) is non-null.
     */
    public record LodWaterNode(MmsRenderableHandle handle,
                               com.openmason.engine.voxel.mms.mmsRegion.MmsRegionMeshHandle regionHandle,
                               float fade) {
        void render() {
            if (regionHandle != null) {
                if (!regionHandle.isClosed() && !regionHandle.region().isDeleted()) {
                    regionHandle.render();
                }
            } else if (handle != null) {
                handle.render();
            }
        }
    }

    /**
     * Texture unit of the pass's scene depth copy. Must not share a unit with any sampler point_lights.glsl
     * pulls in (5 = sun shadow map, 6 = torch shadow array, 7 = MMS quads, 8 = torch indirect atlas): two
     * sampler types on one unit fail every water draw with GL_INVALID_OPERATION once torches are lit.
     */
    public static final int SCENE_DEPTH_TEXTURE_UNIT = 9;
    /** Texture unit of the pass's scene colour copy (clear of every unit the water program's hooks sample). */
    public static final int SCENE_COLOR_TEXTURE_UNIT = 42;

    private final ShaderProgram shader;
    private final CendaRender.Water pass;
    private final WaterFrame frame = new WaterFrame();
    /** The water seen from inside, for the colour its underside mirrors. */
    private final com.openmason.engine.rendering.water.UnderwaterSettings underwater = WaterLook.underwater();

    public WaterRenderer() {
        shader = new ShaderProgram();
        try {
            // The host hooks' includes resolve in this module (a lambda, so the lookup is the game's). They
            // live under shaders/world: the engine's module owns the resource package shaders.water.
            String hooks = ShaderResourceLoader.load("/shaders/world/water_host.glsl",
                    path -> WaterRenderer.class.getResourceAsStream(path));
            shader.createVertexShader(MmsWaterShader.vertexSource());
            shader.createFragmentShader(WaterShaderSource.fragment(new WaterShaderExtension(hooks)));
            shader.link();

            // The octree LOD sets its nodes' fade itself (strict setter).
            shader.createUniform("uLodFade");
            shader.bind();
            shader.setInt(MmsWaterShader.QUADS_UNIFORM, MmsQuadCodec.QUAD_TEXTURE_UNIT);
            com.stonebreak.rendering.gameWorld.clouds.CloudsInFront.bindSampler(shader);
            shader.unbind();
        } catch (Exception e) {
            throw new RuntimeException("Failed to initialize water shader", e);
        }
        pass = CendaRender.createWater();
        pass.settings(WaterLook.settings());
    }

    /**
     * Draws the water meshes of the given chunks (expected back-to-front -
     * reuse the transparent pass's sorted list).
     *
     * @param scene             the running pass, for the scene copies the water shades from
     * @param chunksBackToFront chunks sorted farthest-first
     * @param projection        camera projection matrix
     * @param view              camera view matrix
     * @param cameraPos         camera world position
     * @param time              total elapsed time in seconds (drives waves/flow)
     * @param sunDirection      normalized key light direction: the sun, or the moon at night
     * @param ambientLight      ambient light level 0..1 from TimeOfDay
     * @param wavesEnabled      water animation setting (freezes waves + ripples)
     * @param skyColor          the sky's colour overhead, for reflections that leave the screen
     * @param horizonColor      the clear horizon's colour, for the same
     * @param fogColor          atmospheric fog color (sky color from TimeOfDay)
     * @param fogStart          distance where fog begins (blocks)
     * @param fogEnd            distance of full fog; {@code <= fogStart} disables
     * @param cameraUnderwater  the eye is inside the water: the fog is a volume, measured as a sphere around the
     *                          eye instead of a vertical cylinder
     * @param lodWater          crossfading FastLOD water-sheet nodes for this frame
     *                          (nullable/empty when LOD is off); fully-faded sheets
     *                          come through {@code lodBatcher}'s buckets instead
     * @param lodBatcher        LOD region batcher holding this frame's solid
     *                          water-sheet buckets (null when LOD/regions off)
     * @param lodStamp          the batcher cycle stamp returned by this frame's
     *                          {@code FastLodRenderPass.render}
     * @param clouds            this frame's cloud-shadow uniforms
     * @param cloudBuffer       the clouds already composited over the scene
     *                          this frame (CloudsInFront reads their buffer and
     *                          cloud distances), or null when none apply
     * @param precipitationFog  rain and snow fog in front of the water
     */
    public void render(FrameGraph.Pass scene, List<CubeDraw> chunksBackToFront, Matrix4f projection, Matrix4f view,
                       org.joml.Vector3dc cameraPos, float time, Vector3f sunDirection,
                       float ambientLight, boolean wavesEnabled,
                       Vector3f skyColor, Vector3f horizonColor,
                       Vector3f fogColor, float fogStart, float fogEnd, boolean cameraUnderwater,
                       List<LodWaterNode> lodWater,
                       com.stonebreak.rendering.gameWorld.fastlod.FastLodRegionBatcher lodBatcher,
                       int lodStamp,
                       com.stonebreak.rendering.gameWorld.clouds.CloudUniforms clouds,
                       com.stonebreak.rendering.gameWorld.clouds.CloudRenderer cloudBuffer,
                       com.stonebreak.rendering.gameWorld.weather.PrecipitationFog precipitationFog,
                       com.stonebreak.rendering.gameWorld.fog.GroundFog groundFog) {
        frame.originX = RenderOrigin.blockX();
        frame.originY = RenderOrigin.blockY();
        frame.originZ = RenderOrigin.blockZ();
        frame.projection.set(projection);
        frame.view.set(view);
        // Render space, to difference against the render-space mesh positions.
        RenderOrigin.toRender(cameraPos, frame.camera);
        frame.time = time;
        frame.sunDirection.set(sunDirection);
        frame.sunColor.set(com.stonebreak.rendering.lighting.SceneLight.keyLight());
        frame.ambient = ambientLight;
        frame.skyHorizon.set(horizonColor);
        frame.skyZenith.set(skyColor);
        frame.fogColor.set(fogColor);
        frame.fogStart = fogStart;
        frame.fogEnd = fogEnd;
        // What the underside mirrors past the critical angle: the water's own in-scattered light on a long
        // downward look from the eye's depth, so the mirror sits in the water around it.
        float[] fog = CendaRender.underwaterFog(underwater, UnderwaterFog.depth((float) cameraPos.y()), -0.35f,
                4096f);
        for (int c = 0; c < 3; c++) {
            float lit = underwater.scatterColor[c] * (0.55f * ambientLight + 0.3f * ambientLight);
            frame.underwaterColor.setComponent(c, lit * (float) Math.pow(fog[3 + c], 1.0 / 2.2));
        }
        // Waves fade to zero at the edge of the near-chunk range so wavy near water
        // meets the flat FastLOD sea sheets (which carry no displacement) seamlessly.
        frame.waveFadeEnd = com.stonebreak.config.Settings.getInstance().getRenderDistance()
                * (float) com.stonebreak.world.operations.WorldConfiguration.CHUNK_SIZE;
        frame.flags = (wavesEnabled ? WaterFrame.WAVES : 0)
                | (cameraUnderwater ? WaterFrame.UNDERWATER | WaterFrame.FOG_SPHERICAL : 0);
        frame.sceneDepthUnit = SCENE_DEPTH_TEXTURE_UNIT;
        frame.sceneColorUnit = SCENE_COLOR_TEXTURE_UNIT;

        // The pass shades from the frame's copies of the scene (before any water), sets its GL state and uniforms and
        // leaves the program current for the game's hooks.
        pass.scene(scene.sceneDepth(), scene.sceneColor());
        pass.begin(shader.getProgramId(), frame);
        // The clouds are already over the scene, so water drawn on top would paint over cloud lying in front of
        // it (seen from above the clouds); the fog hook composites it behind that cloud instead.
        var previousCloudTexture =
                com.stonebreak.rendering.gameWorld.clouds.CloudsInFront.enable(shader, cloudBuffer);
        com.stonebreak.rendering.lighting.DynamicLights.applyTo(shader);
        clouds.applyTo(shader);
        groundFog.applyTo(shader);

        // Depth round: the nearest water surface into the depth buffer (no colour). LOD sheets take part, so
        // far water self-occludes exactly like near water; their dissolve discards here too, keeping both
        // rounds' coverage the same.
        drawWaterMeshes(chunksBackToFront, lodWater, lodBatcher, lodStamp);
        // Colour round: only fragments on that nearest surface pass, so exactly one water layer is shaded.
        pass.colorStage();
        drawWaterMeshes(chunksBackToFront, lodWater, lodBatcher, lodStamp);

        GL30.glBindVertexArray(0);
        com.stonebreak.rendering.gameWorld.clouds.CloudsInFront.disable(shader, previousCloudTexture);
        pass.end();
    }

    /** The octree LOD renderer whose drawn nodes' water tops join the water pass (null = none). */
    private com.stonebreak.rendering.gameWorld.fastlod.OctreeLodRenderer octreeLod;

    public void setOctreeLod(com.stonebreak.rendering.gameWorld.fastlod.OctreeLodRenderer octreeLod) {
        this.octreeLod = octreeLod;
    }

    private void drawWaterMeshes(List<CubeDraw> chunksBackToFront, List<LodWaterNode> lodWater,
                                 com.stonebreak.rendering.gameWorld.fastlod.FastLodRegionBatcher lodBatcher,
                                 int lodStamp) {
        // Native chunks render fully solid; the depth prepass makes draw order
        // between water meshes irrelevant (only the nearest layer survives),
        // so LOD sheets can simply follow the chunk list.
        pass.fade(1.0f);
        if (com.stonebreak.rendering.gameWorld.regions.ChunkRegionRenderer.isEnabled()) {
            // One multidraw per 3D region holding WATERQUAD16 geometry, list order kept per region.
            com.stonebreak.rendering.gameWorld.regions.ChunkRegionRenderer.getInstance()
                .drawCubes(chunksBackToFront,
                    com.stonebreak.rendering.gameWorld.regions.ChunkRegionRenderer.LAYER_WATER);
        }
        // Fully-faded LOD sheets: one multidraw per touched LOD region
        // (buckets were filled by this frame's FastLodRenderPass; the same
        // stamp serves both water sub-passes).
        if (lodBatcher != null) {
            lodBatcher.drawWater(lodStamp);
        }
        // Octree LOD nodes' water tops (node-mode records, this frame's drawn nodes).
        if (octreeLod != null) {
            octreeLod.drawWater(shader);
        }
        if (lodWater == null || lodWater.isEmpty()) {
            return;
        }
        // Crossfading sheets (ring edges) draw individually with their fade.
        float boundFade = 1.0f;
        for (LodWaterNode node : lodWater) {
            if (node.fade() != boundFade) {
                pass.fade(node.fade());
                boundFade = node.fade();
            }
            node.render();
        }
        if (boundFade != 1.0f) {
            pass.fade(1.0f);
        }
    }

    /** Releases the shader and the pass. Water mesh handles are owned by their chunks. */
    public void cleanup() {
        if (shader != null) {
            shader.cleanup();
        }
        pass.close();
    }
}
