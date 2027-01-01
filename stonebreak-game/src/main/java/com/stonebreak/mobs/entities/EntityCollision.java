package com.stonebreak.mobs.entities;

import com.stonebreak.abi.LivingAbi;
import com.stonebreak.abi.Scratch;
import org.joml.Vector3dc;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Entities moved through their world ({@code sbg_entity_step}, {@code sbg_entity_fly}): boxes that slide along walls, walk up half a block, land, float
 * and drift in water, and push each other apart. A world does this by itself in every tick; this is for whoever moves one on its own.
 */
public final class EntityCollision {

    /** What everybody walks up without a jump, in blocks. Routes are planned with the same number. */
    public static final float MOB_STEP = 0.5f;

    private EntityCollision() {
    }

    /** Whether its body at that place would be in something solid. */
    public static boolean checkWorldCollision(Entity entity, Vector3dc newPosition) {
        return entity.called(LivingAbi.sbg_entity_blocked(entity.handle(), newPosition.x(), newPosition.y(), newPosition.z())) != 0;
    }

    /** One tick: water or gravity, the move, friction. How deep it is in water is measured before the move. */
    public static void applyEntityPhysics(Entity entity, float deltaTime) {
        entity.tellTraits();
        entity.called(LivingAbi.sbg_entity_step(entity.handle(), deltaTime));
    }

    /**
     * The same for what flies: no gravity, friction or water, its speed is its own.
     *
     * @return whether a wall, and whether floor or ceiling stopped it
     */
    public static boolean[] moveAirborneWithCollision(LivingEntity entity, float deltaTime) {
        entity.tellTraits();
        try (Scratch s = Scratch.open()) {
            MemorySegment blocked = s.bytes(8);
            entity.called(LivingAbi.sbg_entity_fly(entity.handle(), deltaTime, blocked));
            return new boolean[] {blocked.getAtIndex(ValueLayout.JAVA_INT, 0) != 0, blocked.getAtIndex(ValueLayout.JAVA_INT, 1) != 0};
        }
    }
}
