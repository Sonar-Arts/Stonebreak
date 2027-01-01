package com.stonebreak.vehicles;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.VehiclesAbi;
import com.stonebreak.abi.VehiclesAbi.sbg_rider_now;
import com.stonebreak.abi.VehiclesAbi.sbg_riding;
import com.stonebreak.core.Game;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityHost;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.network.packet.vehicle.VehicleActionC2S;
import com.stonebreak.network.packet.vehicle.VehicleMoveC2S;
import com.stonebreak.player.Player;
import org.joml.Vector3dc;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.ref.Reference;
import java.util.List;

/**
 * The local player's side of riding, which is libstonebreak's ({@code sbg_rider}): here what it says is done to the player and sent. Boarding is the
 * server's call: a right-click asks for a seat, and the player sits once the boat's replicated seats name it. While seated the player
 * is carried to the seat every tick instead of running its own physics; in the rower's seat its
 * WASD becomes {@link OarInput}, the boat is simulated here (like the player's own body) and
 * reported to the server at the player-state rate. Getting out is predicted.
 *
 * <p>A {@linkplain Rideable#isCaptor() captor} asks nobody: once its seat names the player they hang
 * from it, whatever they were doing, until the seat names them no more or the captor is gone. They
 * are let go where they are, falling.
 */
public final class PlayerRiding {

    /** How much lower the eyes are seated than standing (the sitting clip's hip drop). */
    public static final float EYE_DROP = 0.6f;

    private final MemorySegment rider = open();
    /** What has the player, by the rider's word; kept here so that it stays as long as it does. */
    private Dinghy boat;
    private Rideable captor;

    private static MemorySegment open() {
        MemorySegment made = VehiclesAbi.sbg_rider_create();
        if (made.address() == 0) throw new IllegalStateException(GameLibrary.error());
        return made.reinterpret(Arena.ofAuto(), VehiclesAbi::sbg_rider_destroy);
    }

    /** After each call that can change it. */
    private void look() {
        Entity in = named(VehiclesAbi.sbg_rider_boat(rider), boat), by = named(VehiclesAbi.sbg_rider_captor(rider), (Entity) captor);
        boat = (Dinghy) in;
        captor = (Rideable) by;
    }

    private static Entity named(long who, Entity known) {
        return who < 0 ? null : known != null && known.who() == who ? known : EntityHost.of(who);
    }

    /** Seated in a boat. */
    public boolean isRiding() {
        return boat != null;
    }

    /** Held in something's talons: the one source of truth for the local player being constrained. */
    public boolean isCaptive() {
        return captor != null;
    }

    public Dinghy getVehicle() {
        return boat;
    }

    /** Body facing (model space) while seated or held. */
    public float seatYaw() {
        if (captor != null) {
            return captor.seatYaw(0);
        }
        return boat != null ? boat.seatYaw(VehiclesAbi.sbg_rider_seat(rider)) : 0f;
    }

    /** Ask the server for a seat in {@code dinghy}. */
    public void requestBoard(Dinghy dinghy) {
        if (dinghy == null) {
            return;
        }
        int networkId = EntityHost.check(VehiclesAbi.sbg_rider_ask(rider, dinghy.handle()));
        Reference.reachabilityFence(dinghy);
        if (networkId >= 0) {
            MultiplayerSession.sendVehicleAction(VehicleActionC2S.BOARD, networkId);
        }
    }

    /**
     * The save had the player seated in the boat at {@code boatPosition} (null: on foot). Once
     * that boat replicates they ask for a seat in it as a right-click would, sitting still on
     * the saved seat meanwhile instead of dropping into the water.
     */
    public void resumeSeat(Vector3dc boatPosition) {
        try (Scratch s = Scratch.open()) {
            VehiclesAbi.sbg_rider_resume(rider, boatPosition == null ? MemorySegment.NULL : s.point(boatPosition));
        }
    }

    /** This frame's oar keys (W/S drive, A/D turn). */
    public void setKeys(boolean forward, boolean backward, boolean left, boolean right) {
        VehiclesAbi.sbg_rider_keys(rider, OarInput.keys(forward, backward, left, right));
    }

    /** Get out (sneak): tells the server and stands up beside the boat at once. */
    public void requestDismount(Player player) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(sbg_riding.BYTES);
            EntityHost.check(VehiclesAbi.sbg_rider_leave(rider, out));
            done(player, out);
        }
    }

    /**
     * One tick, before the player's own physics. Returns true while seated or held — the caller
     * then skips gravity/collision; the player is already on its seat.
     */
    public boolean tick(Player player, float dt) {
        EntityManager entities = Game.getEntityManager();
        MemorySegment all = entities == null ? null : entities.handle();
        boolean carried = tick(player, MultiplayerSession.localPlayerId(), (now, out) ->
            VehiclesAbi.sbg_rider_step(rider, all == null ? MemorySegment.NULL : all, now, dt, out));
        Reference.reachabilityFence(entities);
        return carried;
    }

    /** The same among {@code entities}, for player {@code me}. */
    boolean tickHeld(Player player, List<Entity> entities, int me, float dt) {
        try (Scratch s = Scratch.open()) {
            MemorySegment all = s.bytes(8L * entities.size());
            for (int i = 0; i < entities.size(); i++) all.setAtIndex(ValueLayout.ADDRESS, i, entities.get(i).handle());
            return tick(player, me, (now, out) -> VehiclesAbi.sbg_rider_step_among(rider, all, entities.size(), now, dt, out));
        } finally {
            Reference.reachabilityFence(entities);
        }
    }

    private interface Step {
        int run(MemorySegment now, MemorySegment out);
    }

    private boolean tick(Player player, int me, Step step) {
        try (Scratch s = Scratch.open()) {
            MemorySegment now = s.bytes(sbg_rider_now.BYTES), out = s.bytes(sbg_riding.BYTES);
            sbg_rider_now.set_me(now, me);
            sbg_rider_now.set_dead(now, player.isDead() ? 1 : 0);
            sbg_rider_now.set_strength(now, player.getCharacterStats().getStrength());
            EntityHost.check(step.run(now, out));
            return done(player, out);
        } finally {
            Reference.reachabilityFence(boat);
            Reference.reachabilityFence(captor);
        }
    }

    /** What the rider says is done, in its order; whether the player is carried. */
    private boolean done(Player player, MemorySegment riding) {
        look();
        int did = sbg_riding.get_did(riding), networkId = sbg_riding.get_vehicle(riding);
        double x = sbg_riding.get_at(riding, 0), y = sbg_riding.get_at(riding, 1), z = sbg_riding.get_at(riding, 2);
        if ((did & VehiclesAbi.SBG_RIDER_SEIZED) != 0) {
            player.getConstrained().onSeized(player);
        }
        if ((did & VehiclesAbi.SBG_RIDER_DROPPED) != 0) {
            dropped(player);
        }
        if ((did & VehiclesAbi.SBG_RIDER_ASKS) != 0) {
            MultiplayerSession.sendVehicleAction(VehicleActionC2S.BOARD, networkId);
        }
        if ((did & VehiclesAbi.SBG_RIDER_LEAVES) != 0) {
            MultiplayerSession.sendVehicleAction(VehicleActionC2S.DISMOUNT, networkId);
        }
        if ((did & VehiclesAbi.SBG_RIDER_STANDS) != 0) {
            player.teleport(x, y, z);
        }
        if ((did & VehiclesAbi.SBG_RIDER_REPORTS) != 0) {
            MultiplayerSession.sendVehicleMove(new VehicleMoveC2S(networkId,
                sbg_riding.get_boat(riding, 0), sbg_riding.get_boat(riding, 1), sbg_riding.get_boat(riding, 2), sbg_riding.get_boat_yaw(riding),
                (byte) sbg_riding.get_left(riding), (byte) sbg_riding.get_right(riding)));
        }
        if ((did & VehiclesAbi.SBG_RIDER_CARRIED) == 0) {
            return false;
        }
        if ((did & VehiclesAbi.SBG_RIDER_WAITS) == 0) {
            player.setPosition(x, y, z);
        }
        player.getVelocity().zero();
        player.setOnGround((did & VehiclesAbi.SBG_RIDER_HANGS) == 0);
        return true;
    }

    /**
     * The player is out of the captor's hold before its seat says so: they died, or something else
     * moved them. Its stale seat is not believed again for a moment. Nothing when they are not held.
     */
    public void escape(Player player) {
        freed(player, VehiclesAbi.sbg_rider_escape(rider));
    }

    /** The player is being moved to {@code (x, y, z)}: far enough away, that ends any hold on them. */
    public void onTeleport(Player player, double x, double y, double z) {
        freed(player, VehiclesAbi.sbg_rider_moved(rider, x, y, z));
    }

    private void freed(Player player, int result) {
        boolean free = EntityHost.check(result) != 0;
        look();
        if (free) {
            dropped(player);
        }
    }

    /** Let go in place: they fall from here. */
    private static void dropped(Player player) {
        player.getVelocity().zero();
        // A slot picked just as the talons closed was refused by the server: say which one it is.
        MultiplayerSession.sendHotbarSelect(player.getInventory().getSelectedHotbarSlotIndex());
    }
}
