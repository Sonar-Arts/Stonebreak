package com.stonebreak.vehicles;

import com.stonebreak.core.Game;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.network.packet.vehicle.VehicleActionC2S;
import com.stonebreak.network.packet.vehicle.VehicleMoveC2S;
import com.stonebreak.player.Player;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.util.List;

/**
 * The local player's side of riding. Boarding is the server's call: a right-click asks for a
 * seat, and the player sits once the boat's replicated seats name it. While seated the player
 * is carried to the seat every tick instead of running its own physics; in the rower's seat its
 * WASD becomes {@link OarInput}, the boat is simulated here (like the player's own body) and
 * reported to the server at the player-state rate.
 *
 * <p>Getting out is predicted: the player stands up at once and the stale seat token that may
 * still name it for a moment is ignored.
 *
 * <p>A {@linkplain Rideable#isCaptor() captor} asks nobody: once its seat names the player they hang
 * from it, whatever they were doing, until the seat names them no more or the captor is gone. They
 * are let go where they are, falling.
 */
public final class PlayerRiding {

    /** A board request the server has not answered within this long is dropped. */
    private static final float BOARD_TIMEOUT = 1.5f;
    /** How long a just-left boat's seat may still name the player before it is believed again. */
    private static final float LEAVE_GRACE = 1.5f;
    /** Rower's report period — the player-state rate. */
    private static final float SEND_PERIOD = 0.05f;
    /** Once the ground has streamed in, how long a saved seat waits for its boat to replicate. */
    private static final float RESUME_TIMEOUT = 5f;
    /** How far the boat may lie from where the save had it (it drifts while unmanned). */
    private static final float RESUME_RADIUS = 2f;
    /** How much lower the eyes are seated than standing (the sitting clip's hip drop). */
    public static final float EYE_DROP = 0.6f;

    private Dinghy boat;
    private int seat = -1;
    private Dinghy pending;
    private float pendingAge;
    private Dinghy leftBoat;
    private float leftAge;
    private OarInput input = OarInput.IDLE;
    private float sendTimer;
    /** A loaded save's boat position, until that boat is found (or given up on). */
    private Vector3d resumeAt;
    private float resumeAge;
    /** The pending board request is the saved seat's: hold still until it is answered. */
    private boolean resumedBoard;
    /** What holds the player against their will, or null. */
    private Rideable captor;
    /** The captor they got away from before its seat stopped naming them (death, a teleport). */
    private Rideable escapedFrom;
    private float escapedAge;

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

    public int getSeat() {
        return seat;
    }

    public boolean isRowing() {
        return boat != null && seat == Dinghy.DRIVER_SEAT;
    }

    /** Body facing (model space) while seated or held. */
    public float seatYaw() {
        if (captor != null) {
            return captor.seatYaw(0);
        }
        return boat != null ? boat.seatYaw(seat) : 0f;
    }

    /** Ask the server for a seat in {@code dinghy}. */
    public void requestBoard(Dinghy dinghy) {
        if (boat != null || captor != null || dinghy == null || dinghy.getNetworkId() < 0) {
            return;
        }
        pending = dinghy;
        pendingAge = 0f;
        MultiplayerSession.sendVehicleAction(VehicleActionC2S.BOARD, dinghy.getNetworkId());
    }

    /**
     * The save had the player seated in the boat at {@code boatPosition} (null: on foot). Once
     * that boat replicates they ask for a seat in it as a right-click would, sitting still on
     * the saved seat meanwhile instead of dropping into the water.
     */
    public void resumeSeat(Vector3dc boatPosition) {
        resumeAt = boatPosition == null ? null : new Vector3d(boatPosition);
        resumeAge = 0f;
        resumedBoard = false;
    }

    /** {@link #resumeSeat(Vector3dc)} from a float position (older save model). */
    public void resumeSeat(Vector3f boatPosition) {
        resumeAt = boatPosition == null ? null : new Vector3d(boatPosition);
        resumeAge = 0f;
        resumedBoard = false;
    }

    /** This frame's oar keys (W/S drive, A/D turn). */
    public void setKeys(boolean forward, boolean backward, boolean left, boolean right) {
        input = OarInput.fromKeys(forward, backward, left, right);
    }

    /** Get out (sneak): tells the server and stands up beside the boat at once. */
    public void requestDismount(Player player) {
        if (boat == null) {
            return;
        }
        MultiplayerSession.sendVehicleAction(VehicleActionC2S.DISMOUNT, boat.getNetworkId());
        standUp(player);
    }

    /**
     * One tick, before the player's own physics. Returns true while seated or held — the caller
     * then skips gravity/collision; the player is already on its seat.
     */
    public boolean tick(Player player, float dt) {
        int me = MultiplayerSession.localPlayerId();
        EntityManager entities = Game.getEntityManager();
        if (tickHeld(player, entities != null ? entities.getAllEntities() : List.of(), me, dt)) {
            return true;
        }
        if (leftBoat != null) {
            leftAge += dt;
            if (leftAge > LEAVE_GRACE || Rideable.seatNaming(leftBoat, me) < 0) {
                leftBoat = null;
            }
        }
        if (resumeAt != null) {
            resumeAge += dt;
            Dinghy saved = nearestDinghy(resumeAt);
            if (saved != null || resumeAge > RESUME_TIMEOUT) {
                resumeAt = null;
                requestBoard(saved);
                resumedBoard = pending != null;
            }
        }
        if (pending != null) {
            pendingAge += dt;
            int s = Rideable.seatNaming(pending, me);
            if (s >= 0 && pending != leftBoat) {
                boat = pending;
                seat = s;
                pending = null;
            } else if (pendingAge > BOARD_TIMEOUT || !pending.isAlive()) {
                pending = null;
            }
        }
        if (pending == null) {
            resumedBoard = false;
        }
        if (boat == null) {
            if (resumeAt != null || resumedBoard) {
                player.getVelocity().zero(); // still on the saved seat, waiting for the boat
                player.setOnGround(true);
                return true;
            }
            return false;
        }
        if (player.isDead()) {
            requestDismount(player);
            return false;
        }
        int s = Rideable.seatNaming(boat, me);
        if (!boat.isAlive() || s < 0) {
            standUp(player); // the server stood us up: the boat broke, or someone else took the seat
            return false;
        }
        seat = s;

        if (seat == Dinghy.DRIVER_SEAT) {
            if (!boat.isLocallyControlled()) {
                boat.setLocallyControlled(true);
            }
            float power = DinghyPhysics.rowingPower(player.getCharacterStats().getStrength());
            boat.stepLocal(input, power, dt);
            sendTimer += dt;
            if (sendTimer >= SEND_PERIOD) {
                sendTimer = 0f;
                Vector3d p = boat.getPosition();
                OarInput oars = boat.getOars();
                MultiplayerSession.sendVehicleMove(new VehicleMoveC2S(boat.getNetworkId(),
                        p.x, p.y, p.z, boat.getYaw(), oars.encodeLeft(), oars.encodeRight()));
            }
        } else {
            if (boat.isLocallyControlled()) {
                boat.setLocallyControlled(false);
            }
            // Bring the boat to this frame before sitting on it (the manager interpolates later).
            if (boat.getInterpolator() != null) {
                boat.getInterpolator().apply(boat);
            }
        }

        Vector3d seatPos = boat.seatPosition(seat, new Vector3d());
        player.setPosition(seatPos.x, seatPos.y - RiderSystem.PLAYER_SIT_DROP, seatPos.z);
        player.getVelocity().zero();
        player.setOnGround(true);
        return true;
    }

    // ─── Held against their will ─────────────────────────────────────────────

    /**
     * Follows the captors' replicated seats: hangs the player from the one that names them, lets
     * them drop when none does. Returns whether they are held.
     */
    boolean tickHeld(Player player, List<Entity> entities, int me, float dt) {
        if (escapedFrom != null) {
            escapedAge += dt;
            if (escapedAge > LEAVE_GRACE || Rideable.seatNaming(escapedFrom, me) < 0) {
                escapedFrom = null;
            }
        }
        Rideable holder = captorNaming(entities, me, escapedFrom);
        if (holder == null) {
            if (captor != null) {
                drop(player);
            }
            return false;
        }
        if (captor == null) {
            if (boat != null) {
                leaveBoat();
            }
            pending = null;
            resumeAt = null;
            captor = holder;
            player.getConstrained().onSeized(player);
        }
        captor = holder;
        // Bring the captor to this frame first (the manager interpolates later), or the player trails it.
        if (captor instanceof Entity body && body.getInterpolator() != null) {
            body.getInterpolator().apply(body);
        }
        Vector3d grip = captor.seatPosition(0, new Vector3d());
        player.setPosition(grip.x, grip.y + RiderSystem.playerOffset(captor), grip.z);
        player.getVelocity().zero();
        player.setOnGround(false);
        return true;
    }

    /**
     * The player is out of the captor's hold before its seat says so: they died, or something else
     * moved them. Its stale seat is not believed again for a moment. Nothing when they are not held.
     */
    public void escape(Player player) {
        if (captor == null) {
            return;
        }
        escapedFrom = captor;
        escapedAge = 0f;
        drop(player);
    }

    /** The player is being moved to {@code (x, y, z)}: far enough away, that ends any hold on them. */
    public void onTeleport(Player player, double x, double y, double z) {
        if (captor != null && Rideable.isBeyond(captor, x, y, z)) {
            escape(player);
        }
    }

    /** Lets the player go in place: they fall from here. */
    private void drop(Player player) {
        captor = null;
        player.getVelocity().zero();
        // A slot picked just as the talons closed was refused by the server: say which one it is.
        MultiplayerSession.sendHotbarSelect(player.getInventory().getSelectedHotbarSlotIndex());
    }

    /** The captor among {@code entities} whose seat names player {@code me}, {@code ignored} aside, or null. */
    private static Rideable captorNaming(List<Entity> entities, int me, Rideable ignored) {
        if (me < 0) {
            return null;
        }
        for (Entity e : entities) {
            if (e instanceof Rideable r && r.isCaptor() && r != ignored && r.isAlive()
                    && Rideable.seatNaming(r, me) >= 0) {
                return r;
            }
        }
        return null;
    }

    /** Leaves the seat locally and puts the player beside the boat (or on it, when walled in). */
    private void standUp(Player player) {
        Vector3d spot = exitSpot(leaveBoat(), Game.getWorld());
        player.teleport(spot.x, spot.y, spot.z);
    }

    /** Gives the seat up locally; returns the boat left. */
    private Dinghy leaveBoat() {
        Dinghy from = boat;
        if (from.isLocallyControlled()) {
            from.setLocallyControlled(false);
        }
        boat = null;
        seat = -1;
        input = OarInput.IDLE;
        leftBoat = from;
        leftAge = 0f;
        return from;
    }

    /** Beside the hull (left, then right), else standing on it. */
    static Vector3d exitSpot(Dinghy boat, World world) {
        Vector3d base = boat.getPosition();
        for (float side : new float[]{-1.4f, 1.4f}) {
            Vector3f off = Dinghy.rotateY(side, 0.6f, 0f, boat.getYaw(), new Vector3f());
            Vector3d spot = new Vector3d(base).add(off.x, off.y, off.z);
            if (world != null && isClear(world, spot)) {
                return spot;
            }
        }
        return new Vector3d(base.x, base.y + DinghyPhysics.HULL_HEIGHT + 0.1, base.z);
    }

    private static boolean isClear(World world, Vector3dc feet) {
        long x = (long) Math.floor(feet.x()), y = (long) Math.floor(feet.y()), z = (long) Math.floor(feet.z());
        for (int dy = 0; dy <= 1; dy++) {
            var block = world.getBlockAt(x, y + dy, z);
            if (block != null && block.isSolid()) {
                return false;
            }
        }
        return true;
    }

    /** The replicated dinghy nearest {@code at} within {@link #RESUME_RADIUS}, or null. */
    private static Dinghy nearestDinghy(Vector3dc at) {
        EntityManager em = Game.getEntityManager();
        if (em == null) {
            return null;
        }
        Dinghy best = null;
        float bestDist = RESUME_RADIUS * RESUME_RADIUS;
        for (Entity e : em.getAllEntities()) {
            if (e instanceof Dinghy d && d.isAlive() && d.getNetworkId() >= 0) {
                float dist = (float) d.getPosition().distanceSquared(at);
                if (dist <= bestDist) {
                    bestDist = dist;
                    best = d;
                }
            }
        }
        return best;
    }
}
