package com.stonebreak.blocks.waterSystem;

import com.stonebreak.world.World;
import org.joml.Vector3f;

/**
 * The force of flowing water on entities, as the frozen classes ask for it (#481). What the current of a cell is, is libstonebreak's ({@code bodies.cpp}).
 */
public final class WaterFlowPhysics {

    private WaterFlowPhysics() {
        // Utility class
    }

    /**
     * Applies water flow forces to an entity's velocity: the mean current of the water
     * cells at 3 heights (0.1, half and 0.9 of {@code height} above {@code position.y}) x 5 points
     * (centre and +-0.4 width on x and z), measured by the engine physics over its cell cache.
     *
     * @param velocity Entity's current velocity (will be modified)
     * @return the flow vector that was applied (zero vector if no water was sampled)
     */
    public static Vector3f applyWaterFlowForce(World world, org.joml.Vector3dc position, Vector3f velocity,
                                          float deltaTime, float width, float height) {
        if (world == null) {
            return new Vector3f();
        }
        com.openmason.engine.physics.FluidSample sample = com.stonebreak.world.physics.WorldPhysics.of(world).measureFluid(
                position.x(), position.y(), position.z(), height, width * 0.5f, position.y(), height);
        if (sample.flowSamples == 0) {
            return new Vector3f(0, 0, 0);
        }
        velocity.x += sample.flowX * deltaTime;
        velocity.y += sample.flowY * deltaTime;
        velocity.z += sample.flowZ * deltaTime;
        return new Vector3f(sample.flowX, sample.flowY, sample.flowZ);
    }
}
