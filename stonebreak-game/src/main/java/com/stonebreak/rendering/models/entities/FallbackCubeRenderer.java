package com.stonebreak.rendering.models.entities;

import com.stonebreak.mobs.entities.Entity;
import org.joml.Matrix4f;

/**
 * Last-resort entity visual: a white unit cube scaled/rotated by the entity transform, lit and fogged like any model. Used
 * for any entity type no dedicated renderer claims and as the bobber's fallback.
 */
final class FallbackCubeRenderer {
    private static final float[] WHITE = {1f, 1f, 1f, 1f};

    private final SbeEntityRenderer sbeEntityRenderer;

    FallbackCubeRenderer(SbeEntityRenderer sbeEntityRenderer) {
        this.sbeEntityRenderer = sbeEntityRenderer;
    }

    void render(Entity entity, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                com.stonebreak.world.World world, org.joml.Vector3dc cameraPos) {
        sbeEntityRenderer.renderCube(SbePoseSolver.baseMatrix(entity.getPosition(), entity.getRotation().y, entity.getScale()),
                WHITE, false, viewMatrix, projectionMatrix, world, cameraPos);
    }
}
