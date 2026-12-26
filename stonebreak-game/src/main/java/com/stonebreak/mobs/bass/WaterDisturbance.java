package com.stonebreak.mobs.bass;

import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.ai.behavior.PlayerLocator;
import com.stonebreak.vehicles.Dinghy;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * What a fish feels through the water: a player with any part of them in it, still or not, and a boat
 * with a player in it that is under way. Someone on the bank, or in a boat lying still, it does not.
 */
final class WaterDisturbance {

    /** How near, in blocks, a disturbance must be to be felt. */
    static final float RADIUS = 8f;
    /** A boat slower than this is lying still: bobbing, or only just settling. */
    private static final float BOAT_UNDER_WAY = 0.3f;

    private WaterDisturbance() {
    }

    /** Where the disturbance nearest to {@code from} is, or null while the water is quiet. */
    static Vector3d near(World world, PlayerLocator players, Vector3dc from) {
        Vector3d[] nearest = new Vector3d[1];
        players.forEachPlayer(from, RADIUS, player -> {
            if (players.isInWater(player.id())) {
                nearest[0] = nearer(from, nearest[0], player.position());
            }
        });
        EntityManager entities = world != null ? world.getEntityManager() : null;
        if (entities != null) {
            for (Entity entity : entities.getEntitiesInRange(from, RADIUS)) {
                if (entity instanceof Dinghy boat && boat.carriesPlayer() && boat.speedOverWater() > BOAT_UNDER_WAY) {
                    nearest[0] = nearer(from, nearest[0], boat.getPosition());
                }
            }
        }
        return nearest[0];
    }

    private static Vector3d nearer(Vector3dc from, Vector3d best, Vector3d other) {
        return best == null || other.distanceSquared(from) < best.distanceSquared(from) ? other : best;
    }
}
