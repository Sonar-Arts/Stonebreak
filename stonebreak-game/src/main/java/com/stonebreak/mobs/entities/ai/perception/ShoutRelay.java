package com.stonebreak.mobs.entities.ai.perception;

import com.stonebreak.mobs.entities.LivingEntity;
import org.joml.Vector3dc;

/**
 * Carries an alerted mob's shout to its packmates (#321): same-type mobs within the shout range
 * who track awareness hear where the player was last known, and which player it was. In a world libstonebreak does that by itself; this is for tests.
 */
@FunctionalInterface
public interface ShoutRelay {

    /** @param targetId the player the shouter is after ({@code PlayerLocator} id) */
    void shout(LivingEntity shouter, Vector3dc lastKnown, int targetId, float range);

    /** Nobody hears; for tests and loners. */
    ShoutRelay NONE = (shouter, lastKnown, targetId, range) -> { };
}
