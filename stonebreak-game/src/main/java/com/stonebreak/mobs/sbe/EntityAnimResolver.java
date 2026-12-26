package com.stonebreak.mobs.sbe;

import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.LivingEntity;

/**
 * Resolves an entity's current SBE animation-state name from its AI behaviour state, for any
 * SBE-driven mob. Server-safe (no OpenGL / rendering dependencies) so the authoritative side can
 * compute the state to replicate ({@code EntityReplicationRegistry}); the client maps it back onto a shadow
 * mob's AI through {@link MobStateMapping#behaviorState}.
 */
public final class EntityAnimResolver {

    private EntityAnimResolver() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * The state {@code entity} replicates: its own {@link Entity#networkVisualState} (a Dire Vulture's
     * clip and whoever is in its talons), else the animation-state name its AI is in; {@code null} for
     * one with neither (drops, remote players, etc.).
     */
    public static String sbeState(Entity entity) {
        String own = entity.networkVisualState();
        if (own == null && entity instanceof LivingEntity living && living.getAI() != null) {
            return MobStateMapping.sbeState(living.getType(), living.getAI().getCurrentState());
        }
        return own;
    }
}
