package com.stonebreak.mobs.entities;

import com.stonebreak.abi.LivingAbi;

/** What water does to whatever is in it: it holds it up until about half of it is under, and slows it ({@code sbg_water_*}). */
public final class EntityWaterPhysics {

    private EntityWaterPhysics() {
    }

    /** How much of {@code entity} is under water, 0..1, from the feet of a creature up. */
    public static float submersion(Entity entity) {
        float under = LivingAbi.sbg_entity_submersion(entity.handle());
        entity.called(0);
        return under;
    }

    /** The speed up or down after a tick of weight, lift and drag. What is under rises, whatever it weighs. */
    public static float verticalVelocityAfter(float velocityY, float submersion, float deltaTime) {
        return LivingAbi.sbg_water_rise(velocityY, submersion, deltaTime);
    }

    /** How much of its speed along the ground is left to what is so deep in water. */
    public static float speedFactor(float submersion) {
        return LivingAbi.sbg_water_slows(submersion);
    }
}
