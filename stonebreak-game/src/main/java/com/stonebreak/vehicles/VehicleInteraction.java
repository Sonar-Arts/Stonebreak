package com.stonebreak.vehicles;

import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.VehiclesAbi;
import com.stonebreak.core.Game;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityHost;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.network.packet.vehicle.VehicleActionC2S;
import com.stonebreak.player.Player;
import com.stonebreak.player.interaction.RaycastEngine;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3i;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.ref.Reference;

/**
 * The local player's clicks on vehicles: right-click a dinghy to board it, right-click with the
 * dinghy item to put one down, left-click a dinghy to strike it. Every action is a request — the
 * server owns vehicles — but placing predicts the item leaving the hand.
 */
public final class VehicleInteraction {

    /** Reach for boarding and striking, the same as melee. */
    static final float REACH = RaycastEngine.ENTITY_ATTACK_RANGE;

    private VehicleInteraction() {
        throw new UnsupportedOperationException("Utility class");
    }

    /** Right press: board the dinghy under the crosshair. True when one was targeted. */
    public static boolean tryBoard(Player player) {
        if (player.getRiding().isRiding()) {
            return false;
        }
        Dinghy target = targeted(player);
        if (target == null) {
            return false;
        }
        player.getRiding().requestBoard(target);
        return true;
    }

    /** Left press: strike the dinghy under the crosshair. True when one was targeted. */
    public static boolean tryHit(Player player) {
        Dinghy target = targeted(player);
        if (target == null || target == player.getRiding().getVehicle()) {
            return false;
        }
        MultiplayerSession.sendVehicleAction(VehicleActionC2S.HIT, target.getNetworkId());
        return true;
    }

    /**
     * Right press with the dinghy item: put it on the water (or ground) under the crosshair, bow
     * pointing where the player looks. True when the held item is a dinghy (used or not).
     */
    public static boolean tryPlace(Player player, ItemStack held) {
        if (held.isEmpty() || held.getItem() != ItemType.DINGHY) {
            return false;
        }
        EntityManager boats = Game.getEntityManager();
        Vector3i hit = player.getRaycastEngine().raycastIncludingWater();
        if (boats == null || hit == null || player.getRiding().isRiding()) {
            return true;
        }
        Vector3d pos = placement(boats, hit);
        if (pos == null) {
            return true;
        }
        Vector3f front = player.getCamera().getFront();
        float yaw = com.openmason.engine.model.ModelFacing.yawToward(front.x, front.z);
        if (MultiplayerSession.sendVehiclePlace(pos, yaw)) {
            player.getInventory().removeItem(ItemType.DINGHY, 1);
        }
        return true;
    }

    /** Where a dinghy goes for a crosshair hit on {@code hit}: afloat on water, else on top; null for no room. */
    static Vector3d placement(EntityManager boats, Vector3i hit) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(24);
            return EntityHost.check(VehiclesAbi.sbg_boats_spot(boats.handle(), hit.x, hit.y, hit.z, out)) == 0 ? null
                : new Vector3d(out.getAtIndex(ValueLayout.JAVA_DOUBLE, 0), out.getAtIndex(ValueLayout.JAVA_DOUBLE, 1), out.getAtIndex(ValueLayout.JAVA_DOUBLE, 2));
        } finally {
            Reference.reachabilityFence(boats);
        }
    }

    /** The nearest dinghy along the crosshair within reach and not behind terrain, or null. */
    static Dinghy targeted(Player player) {
        EntityManager em = Game.getEntityManager();
        if (em == null) {
            return null;
        }
        Vector3d origin = new Vector3d(player.getCamera().getPosition());
        Vector3f dir = new Vector3f(player.getCamera().getFront()).normalize();
        Entity best;
        float bestT;
        try (Scratch s = Scratch.open()) {
            MemorySegment at = s.bytes(4);
            long who = VehiclesAbi.sbg_boats_cross(em.handle(), s.point(origin), s.floats(dir.x, dir.y, dir.z), REACH + thirdPersonSlack(player), at);
            EntityHost.check(who == GameAbi.SBG_ERROR ? GameAbi.SBG_ERROR : GameAbi.SBG_OK);
            best = who < 0 ? null : EntityHost.of(who);
            bestT = at.get(ValueLayout.JAVA_FLOAT, 0);
        } finally {
            Reference.reachabilityFence(em);
        }
        if (best == null || player.getRaycastEngine().distanceToFirstSolid(origin, dir, bestT) < bestT) {
            return null;
        }
        return (Dinghy) best;
    }

    /** The third-person camera sits up to 4 blocks behind the eyes; reach is from the eyes. */
    private static float thirdPersonSlack(Player player) {
        return player.getPerspective() == Player.Perspective.THIRD_PERSON
                ? (float) player.getCamera().getPosition().distance(player.getRaycastEngine().eyeOrigin()) : 0f;
    }
}
