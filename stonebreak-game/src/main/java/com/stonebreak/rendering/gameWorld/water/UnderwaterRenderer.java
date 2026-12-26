package com.stonebreak.rendering.gameWorld.water;

import com.openmason.engine.rendering.CendaRender;
import com.openmason.engine.rendering.RenderOrigin;
import com.openmason.engine.rendering.frame.FrameGraph;
import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.openmason.engine.rendering.shaders.ShaderResourceLoader;
import com.openmason.engine.rendering.water.UnderwaterFrame;
import com.openmason.engine.rendering.water.UnderwaterShaderSource;
import com.openmason.engine.rendering.water.WaterShaderExtension;
import com.stonebreak.rendering.gameWorld.clouds.CloudShadowCache;
import com.stonebreak.rendering.gameWorld.clouds.CloudUniforms;
import com.stonebreak.rendering.gameWorld.shadow.ShadowMapRenderer;
import org.joml.Matrix4f;
import org.joml.Vector3dc;
import org.joml.Vector3f;

/**
 * Stonebreak's driver of the engine's underwater pass ({@link CendaRender.Underwater}, OpenMason #124): while the
 * eye is inside water, the finished frame is redrawn once as seen through the water between each pixel and the
 * eye. The optics are the engine's; the look is the game's ({@link WaterLook#underwater()}), and so is the
 * surface the depth is measured from ({@link WaterSurface}). The game also tells the pass where the sun reaches
 * the water ({@code shaders/world/underwater_host.glsl}: the sun's shadow map and the clouds), so shafts and
 * caustics stop in a mountain's or a cloud bank's shadow.
 */
public final class UnderwaterRenderer {

    /** Dev A/B: {@code -Dstonebreak.underwaterSunCheck=off} draws shafts and caustics wherever the surface is. */
    private static final boolean SUN_CHECK = !"off".equals(System.getProperty("stonebreak.underwaterSunCheck"));

    private final CendaRender.Underwater pass;
    /** The engine's stages with the game's sun-visibility hook, linked here so its uniforms can be set. */
    private final ShaderProgram shader;
    private final UnderwaterFrame frame = new UnderwaterFrame();

    public UnderwaterRenderer() {
        shader = new ShaderProgram();
        try {
            // Under shaders/world: the engine's module owns the resource package shaders.water.
            String hooks = ShaderResourceLoader.load("/shaders/world/underwater_host.glsl",
                    path -> UnderwaterRenderer.class.getResourceAsStream(path));
            shader.createVertexShader(UnderwaterShaderSource.vertex());
            shader.createFragmentShader(UnderwaterShaderSource.fragment(new WaterShaderExtension(hooks)));
            shader.link();
        } catch (Exception e) {
            throw new RuntimeException("Failed to initialize underwater shader", e);
        }
        pass = CendaRender.createUnderwater();
        pass.settings(WaterLook.underwater());
    }

    /**
     * Redraws the bound framebuffer's colour through the water.
     *
     * @param scene        the running pass, for the scene copies it is redrawn from
     * @param cameraPos    camera world position
     * @param surfaceY     world height of the water surface above the camera
     * @param sunDirection normalized key light direction: the sun, or the moon at night
     * @param ambientLight ambient light level 0..1
     * @param sunShadows   this frame's sun shadow map
     * @param clouds       this frame's cloud-shadow uniforms
     * @param cloudCache   this frame's cloud-shadow column cache
     */
    public void render(FrameGraph.Pass scene, Matrix4f projection, Matrix4f view, Vector3dc cameraPos, float surfaceY, float time,
                       Vector3f sunDirection, float ambientLight, ShadowMapRenderer sunShadows,
                       CloudUniforms clouds, CloudShadowCache cloudCache) {
        frame.originX = RenderOrigin.blockX();
        frame.originY = RenderOrigin.blockY();
        frame.originZ = RenderOrigin.blockZ();
        frame.projection.set(projection);
        frame.view.set(view);
        RenderOrigin.toRender(cameraPos, frame.camera);
        // Render space, exact: the difference of two nearby world heights.
        frame.surfaceY = (float) (surfaceY - (double) RenderOrigin.blockY());
        frame.time = time;
        frame.sunDirection.set(sunDirection);
        frame.sunColor.set(com.stonebreak.rendering.lighting.SceneLight.keyLight());
        frame.ambient = ambientLight;
        frame.sceneDepthUnit = WaterRenderer.SCENE_DEPTH_TEXTURE_UNIT;
        frame.sceneColorUnit = WaterRenderer.SCENE_COLOR_TEXTURE_UNIT;
        pass.scene(scene.sceneDepth(), scene.sceneColor());
        if (!SUN_CHECK) {
            pass.draw(frame);
            return;
        }
        // The hook's uniforms first; the pass sets its own on the same program and draws with it.
        shader.bind();
        sunShadows.applyToShader(shader);
        clouds.applyTo(shader);
        cloudCache.applyTo(shader);
        try {
            pass.draw(shader.getProgramId(), frame);
        } finally {
            shader.unbind();
        }
    }

    public void cleanup() {
        pass.close();
        shader.cleanup();
    }
}
