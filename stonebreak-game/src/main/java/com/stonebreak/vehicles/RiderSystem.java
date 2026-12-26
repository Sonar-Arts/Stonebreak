package com.stonebreak.vehicles;

import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.IllusionDecoy;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.RemotePlayer;
import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.player.PlayerConstants;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.List;
import java.util.function.IntFunction;

/**
 * Per-tick seat bookkeeping, run by the EntityManager after every entity has moved:
 * <ul>
 *   <li><b>Server</b> — a mob that bumps into a dinghy with a free stern seat climbs in;</li>
 *   <li><b>Client</b> — the replicated seat tokens are bound to the shadows they name (mob
 *       shadows, remote players), and unbound when they leave;</li>
 *   <li><b>Both</b> — every seated entity is carried to its seat and faces the way it does.</li>
 * </ul>
 * The local player is not an entity; {@link PlayerRiding} seats it.
 */
public final class RiderSystem {

    /**
     * How far below the bench top a seated player's position (its feet) sits: on the dinghy's
     * floorboards (bench 0.406, floor 0.125). The sitting clip drops the hips to match.
     */
    public static final float PLAYER_SIT_DROP = 0.28f;

    /** A seated rider's velocity (setVelocity copies it). */
    private static final Vector3f AT_REST = new Vector3f();

    private RiderSystem() {
        throw new UnsupportedOperationException("Utility class");
    }

    /** Server tick: mobs bumping into a boat board it, then riders are seated. */
    public static void updateServer(List<Entity> entities) {
        for (Entity e : entities) {
            if (e instanceof Dinghy boat && boat.isAlive() && !boat.isNetworkShadow()
                    && boat.isSeatFree(Dinghy.PASSENGER_SEAT)) {
                boardBumpingMob(boat, entities);
            }
        }
        placeRiders(entities);
    }

    /**
     * Client tick: bind the shadows named by each vehicle's seat tokens, then seat them.
     * {@code entityByNetworkId} resolves a replicated entity's shadow; {@code localPlayerId}
     * is skipped (the local player seats itself).
     */
    public static void updateClient(List<Entity> entities, IntFunction<Entity> entityByNetworkId,
                                    int localPlayerId) {
        for (Entity e : entities) {
            if (e.getVehicle() != null && !stillNamedBy(e.getVehicle(), e)) {
                e.setVehicle(null, -1);
            }
        }
        for (Entity e : entities) {
            if (!(e instanceof Rideable vehicle) || !vehicle.isAlive()) {
                continue;
            }
            for (int seat = 0; seat < vehicle.seatCount(); seat++) {
                Entity rider = resolve(vehicle.seatToken(seat), entities, entityByNetworkId, localPlayerId);
                if (rider != null && rider.getVehicle() != vehicle) {
                    rider.setVehicle(vehicle, seat);
                }
            }
        }
        placeRiders(entities);
    }

    /** Carries every seated entity to its seat; stands up riders of a vanished vehicle. */
    static void placeRiders(List<Entity> entities) {
        Vector3d seatPos = new Vector3d();
        for (Entity rider : entities) {
            Rideable vehicle = rider.getVehicle();
            if (vehicle == null) {
                continue;
            }
            if (!vehicle.isAlive() || !rider.isAlive()) {
                rider.setVehicle(null, -1);
                continue;
            }
            int seat = rider.getSeatIndex();
            vehicle.seatPosition(seat, seatPos);
            rider.setPosition(seatPos.x, seatPos.y + seatOffset(vehicle, rider), seatPos.z);
            rider.setVelocity(AT_REST);
            if (!(rider instanceof RemotePlayer)) {
                // A player's yaw is its look; its figure takes the body facing from the seat.
                rider.setYaw(riderYaw(rider, vehicle.seatYaw(seat)));
            }
        }
    }

    /**
     * Vertical offset from the seat point to a rider's position. On a bench players sit and mobs
     * stand; in a captor's grip both hang below it by their own height.
     */
    static float seatOffset(Rideable vehicle, Entity rider) {
        if (rider instanceof RemotePlayer) {
            return playerOffset(vehicle);
        }
        // A mob's position is its hip, a leg above its feet.
        float feetToPosition = rider instanceof LivingEntity living ? living.getLegHeight() : 0f;
        return vehicle.isCaptor() ? feetToPosition - rider.getHeight() : feetToPosition;
    }

    /** Vertical offset from {@code vehicle}'s seat point to a player's feet. */
    static float playerOffset(Rideable vehicle) {
        return vehicle.isCaptor() ? -PlayerConstants.PLAYER_HEIGHT : -PLAYER_SIT_DROP;
    }

    /**
     * Entity yaw that faces a rider the seat's way: the boat and every rider are models facing -Z
     * (the model standard), so a rider sits at the seat's own yaw.
     */
    static float riderYaw(Entity rider, float seatYaw) {
        return seatYaw;
    }

    private static void boardBumpingMob(Dinghy boat, List<Entity> entities) {
        Entity.BoundingBox hull = boat.getBoundingBox();
        for (Entity e : entities) {
            if (!(e instanceof LivingEntity mob) || e instanceof RemotePlayer || !mob.isAlive()
                    || mob.isRiding() || mob.isNetworkShadow() || mob.getAI() == null || mob.isAquatic()) {
                continue;
            }
            if (overlaps(hull, mob.getBoundingBox()) && boat.boardMob(mob)) {
                mob.getAI().setState(MobBehaviorState.IDLE);
                return;
            }
        }
    }

    private static boolean overlaps(Entity.BoundingBox a, Entity.BoundingBox b) {
        return a.minX < b.maxX && a.maxX > b.minX
                && a.minY < b.maxY && a.maxY > b.minY
                && a.minZ < b.maxZ && a.maxZ > b.minZ;
    }

    private static boolean stillNamedBy(Rideable vehicle, Entity rider) {
        int seat = rider.getSeatIndex();
        if (!vehicle.isAlive() || seat < 0 || seat >= vehicle.seatCount()) {
            return false;
        }
        String token = vehicle.seatToken(seat);
        if (rider instanceof RemotePlayer rp) {
            return SeatToken.playerId(token) == rp.getPlayerId();
        }
        return SeatToken.entityId(token) == rider.getNetworkId();
    }

    private static Entity resolve(String token, List<Entity> entities,
                                  IntFunction<Entity> entityByNetworkId, int localPlayerId) {
        int entityId = SeatToken.entityId(token);
        if (entityId != SeatToken.NONE) {
            return entityByNetworkId.apply(entityId);
        }
        int playerId = SeatToken.playerId(token);
        if (playerId == SeatToken.NONE || playerId == localPlayerId) {
            return null;
        }
        for (Entity e : entities) {
            if (e instanceof RemotePlayer rp && rp.getPlayerId() == playerId
                    && !(e instanceof IllusionDecoy)) {
                return rp;
            }
        }
        return null;
    }
}
