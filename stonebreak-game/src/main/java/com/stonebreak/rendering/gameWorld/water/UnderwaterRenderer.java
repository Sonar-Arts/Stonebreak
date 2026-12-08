package com.stonebreak.rendering.gameWorld.water;

import com.openmason.engine.rendering.CendaRender;
import com.openmason.engine.rendering.RenderOrigin;
import com.openmason.engine.rendering.water.UnderwaterFrame;
import org.joml.Matrix4f;
import org.joml.Vector3dc;
import org.joml.Vector3f;

/**
 * Stonebreak's driver of the engine's underwater pass ({@link CendaRender.Underwater}, OpenMason #124): while the
 * eye is inside water, the finished frame is redrawn once as seen through the water between each pixel and the
 * eye. The optics are the engine's; the look is the game's ({@link WaterLook#underwater()}), and so is the
 * surface the depth is measured from ({@link WaterSurface}).
 */
public final class UnderwaterRenderer {

    private final CendaRender.Underwater pass;
    private final UnderwaterFrame frame = new UnderwaterFrame();

    public UnderwaterRenderer() {
        pass = CendaRender.createUnderwater();
        pass.settings(WaterLook.underwater());
    }

    /**
     * Redraws the bound framebuffer's colour through the water.
     *
     * @param cameraPos    camera world position
     * @param surfaceY     world height of the water surface above the camera
     * @param sunDirection normalized key light direction: the sun, or the moon at night
     * @param ambientLight ambient light level 0..1
     */
    public void render(Matrix4f projection, Matrix4f view, Vector3dc cameraPos, float surfaceY, float time,
                       Vector3f sunDirection, float ambientLight) {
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
        pass.draw(frame);
    }

    public void cleanup() {
        pass.close();
    }
}
