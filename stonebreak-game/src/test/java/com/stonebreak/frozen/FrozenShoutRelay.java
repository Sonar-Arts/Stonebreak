package com.stonebreak.frozen;

import com.stonebreak.mobs.entities.ai.perception.*;

import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.world.World;
import org.joml.Vector3dc;

/**
 * Carries an alerted mob's shout to its packmates (#321): same-type mobs within the shout range
 * who track awareness hear where the player was last known, and which player it was.
 */
@FunctionalInterface
public interface FrozenShoutRelay {

    /** @param targetId the player the shouter is after ({@code PlayerLocator} id) */
    void shout(LivingEntity shouter, Vector3dc lastKnown, int targetId, float range);

    /** Nobody hears; for tests and loners. */
    FrozenShoutRelay NONE = (shouter, lastKnown, targetId, range) -> { };

    /** Through the shouter's own world's entity manager — the authoritative one on the server. */
    FrozenShoutRelay WORLD = (shouter, lastKnown, targetId, range) -> {
        World world = shouter.getWorld();
        EntityManager entities = world != null ? world.getEntityManager() : null;
        if (entities == null || range <= 0f) {
            return;
        }
        for (Entity e : entities.getEntitiesInRange(shouter.getPosition(), range)) {
            if (e != shouter && e.getType() == shouter.getType() && e instanceof LivingEntity mate) {
                FrozenAwarenessController awareness = FrozenMinds.awareness(mate);
                if (awareness != null) {
                    awareness.hearShout(lastKnown, targetId);
                }
            }
        }
    };
}
