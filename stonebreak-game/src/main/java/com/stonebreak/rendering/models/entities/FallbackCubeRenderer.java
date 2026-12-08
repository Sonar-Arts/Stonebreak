package com.stonebreak.rendering.models.entities;

import com.openmason.engine.rendering.RenderOrigin;
import com.stonebreak.mobs.entities.Entity;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import com.stonebreak.rendering.gameWorld.UnderwaterFog;
import com.stonebreak.rendering.gameWorld.weather.WeatherFog;

/**
 * Last-resort entity visual: a white, world-lit unit cube scaled/rotated by the
 * entity transform, with underwater fog when the camera is submerged. Used for
 * any entity type no dedicated renderer claims and as the bobber's fallback.
 */
final class FallbackCubeRenderer {
    private final SimpleCubePipeline pipeline;

    // 1x1 white texture for the fallback cube.
    private int fallbackTexture;

    FallbackCubeRenderer(SimpleCubePipeline pipeline) {
        this.pipeline = pipeline;
    }

    void initialize() {
        fallbackTexture = SolidColorTexture.create(255, 255, 255, 255);
    }

    void render(Entity entity, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                com.stonebreak.world.World world, org.joml.Vector3dc cameraPos) {
        float fogDensity = 0.0f;
        Vector3f fogColor = new Vector3f(0.1f, 0.3f, 0.5f);
        if (world != null && cameraPos != null
                && world.isPositionUnderwater((int) Math.floor(cameraPos.x()),
                        (int) Math.floor(cameraPos.y()), (int) Math.floor(cameraPos.z()))) {
            // The water's volume is the underwater pass's, over the whole frame
            // (see UnderwaterFog): the shader adds none of its own.
            fogDensity = UnderwaterFog.SHADER_FOG_DENSITY;
        } else if (cameraPos != null) {
            // Rain and snow fog, as the terrain behind the entity gets it.
            fogDensity = WeatherFog.density();
            WeatherFog.color(fogColor);
        }

        pipeline.begin(fallbackTexture, viewMatrix, projectionMatrix,
                cameraPos != null ? cameraPos : new org.joml.Vector3d(),
                fogDensity, fogColor, entity, true);

        Matrix4f modelMatrix = RenderOrigin
            .modelAt(entity.getPosition().x, entity.getPosition().y, entity.getPosition().z)
            .rotateY((float) Math.toRadians(entity.getRotation().y))
            .scale(entity.getScale());

        pipeline.setModel(modelMatrix);

        pipeline.bindCube();
        pipeline.drawCube();
        pipeline.unbindCube();

        pipeline.end();
    }

    void cleanup() {
        SolidColorTexture.delete(fallbackTexture);
    }
}
