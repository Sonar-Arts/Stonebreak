package com.stonebreak.vehicles;

import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.VehiclesAbi;
import com.stonebreak.abi.VehiclesAbi.sbg_boat;
import com.stonebreak.abi.LivingAbi.sbg_seat;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.lang.foreign.MemorySegment;
import java.lang.ref.Reference;

/**
 * A two-seat rowing boat ({@code SB_Dinghy.sbe}), which is libstonebreak's altogether ({@code sbg_boat}); this is its handle. Seat 0 is the rower's thwart
 * beside the oarlocks — only a player there can row; seat 1 is the stern seat, for a second player or a mob that bumps into the boat.
 *
 * <p>Authority: the server owns the boat and its seats. While a player rows it, that player's client simulates the boat and reports where it is
 * ({@link PlayerRiding}), the same way players report their own movement; otherwise the server simulates it (drifting, settling on the bank).
 * Seats and the oars cross the wire as this entity's visual state ({@link #networkVisualState}),
 * so every client rows the oars and places the riders the same way.
 *
 * <p>Model space: the bow points to -Z at yaw 0, so the boat's forward is {@code (-sin yaw, -cos yaw)}.
 */
public class Dinghy extends Entity implements Rideable {

    public static final int DRIVER_SEAT = VehiclesAbi.SBG_BOAT_ROWER;
    public static final int PASSENGER_SEAT = VehiclesAbi.SBG_BOAT_STERN;

    /** The entity type's maxHealth is the hit count. */
    public static final int HITS_TO_BREAK = VehiclesAbi.SBG_BOAT_HITS;

    private final MemorySegment boat = own(VehiclesAbi.sbg_boat_values(handle()), sbg_boat.BYTES);
    private final OarStroke stroke = new OarStroke(sbg_boat.slice_stroke(boat, 0));

    public Dinghy(World world, Vector3dc position, float yawDeg) {
        super(world, position, desc -> VehiclesAbi.sbg_boat_create(desc, yawDeg));
    }

    @Override
    public EntityType getType() {
        return EntityType.DINGHY;
    }

    // ─── Simulation ──────────────────────────────────────────────────────────

    /** As its world ticks it: a rowing player's client moves the boat; the server only simulates it unmanned. */
    @Override
    public void update(float deltaTime) {
        called(com.stonebreak.abi.LivingAbi.sbg_entity_tick(handle(), deltaTime));
    }

    /** Server: how fast the boat is moving level, in blocks per second, rowed or adrift. */
    public float speedOverWater() {
        return sbg_boat.get_speed(boat);
    }

    /** Server: the rowing player's client reports where the boat is now. */
    public void applyDriverMove(double x, double y, double z, float yawDeg, OarInput input) {
        called(VehiclesAbi.sbg_boat_moved(handle(), x, y, z, yawDeg, input.left(), input.right()));
    }

    @Override
    public boolean isSelfPropelled() {
        return true;
    }

    /** Client: the local player rows it, so it does not follow the server. */
    @Override
    public boolean isLocallyControlled() {
        return sbg_boat.get_rowed_here(boat) != 0;
    }

    public OarInput getOars() {
        return new OarInput(sbg_boat.get_left(boat), sbg_boat.get_right(boat));
    }

    public OarStroke getStroke() {
        return stroke;
    }

    /** Shadows skip {@link #update}: row the oars from the replicated input. */
    @Override
    public void updateClientVisuals(float deltaTime) {
        called(VehiclesAbi.sbg_boat_show(handle(), deltaTime));
    }

    // ─── Seats ───────────────────────────────────────────────────────────────

    @Override
    public Vector3d seatPosition(int seat, Vector3d dest) {
        try (Scratch s = Scratch.open()) {
            MemorySegment at = s.bytes(sbg_seat.BYTES);
            called(VehiclesAbi.sbg_vehicle_seat(handle(), seat, at));
            return dest.set(sbg_seat.get_x(at), sbg_seat.get_y(at), sbg_seat.get_z(at));
        }
    }

    /** Both riders face the bow: the oar handles sit just bow-ward of the thwart. */
    @Override
    public float seatYaw(int seat) {
        return getYaw();
    }

    /** Server: seats player {@code playerId}, rower's seat first; the seat taken, or -1 when full. */
    public int boardPlayer(int playerId) {
        return seatOr(called(VehiclesAbi.sbg_boat_board(handle(), playerId)));
    }

    /** Server: seats a mob on the stern seat — the oars are for players. False when taken. */
    public boolean boardMob(Entity mob) {
        boolean in = called(VehiclesAbi.sbg_boat_take(handle(), mob.handle())) != 0;
        Reference.reachabilityFence(mob);
        return in;
    }

    /** Server: frees whatever seat player {@code playerId} holds. */
    public void dismountPlayer(int playerId) {
        called(VehiclesAbi.sbg_boat_leave(handle(), playerId));
    }

    /** Server: stands every rider up (the boat broke or unloaded); mobs climb out over the side. */
    public void dismountAll() {
        called(VehiclesAbi.sbg_boat_empty(handle()));
    }

    public boolean isSeatFree(int seat) {
        return called(VehiclesAbi.sbg_boat_free(handle(), seat)) != 0;
    }

    public int seatOfPlayer(int playerId) {
        return seatOr(called(VehiclesAbi.sbg_boat_seat_of(handle(), playerId)));
    }

    private static int seatOr(int seat) {
        return Math.max(seat, -1);
    }

    /** Server: whether a player is in any of its seats. */
    public boolean carriesPlayer() {
        return sbg_boat.get_player(boat, DRIVER_SEAT) >= 0 || sbg_boat.get_player(boat, PASSENGER_SEAT) >= 0;
    }

    public int driverPlayerId() {
        return sbg_boat.get_player(boat, DRIVER_SEAT);
    }

    // ─── Breaking ────────────────────────────────────────────────────────────

    /** Server: one hit; true when this one breaks the boat. */
    public boolean hit() {
        return called(VehiclesAbi.sbg_boat_hit(handle())) != 0;
    }

    public void setHits(int hits) {
        called(VehiclesAbi.sbg_boat_hits_set(handle(), hits));
    }

    /** Distance along the ray to the hull as it lies, or {@link Float#MAX_VALUE} on a miss. */
    public float rayIntersect(Vector3dc origin, Vector3f dir) {
        try (Scratch s = Scratch.open()) {
            return VehiclesAbi.sbg_boat_cross(handle(), s.point(origin), s.floats(dir.x, dir.y, dir.z));
        } finally {
            Reference.reachabilityFence(this);
        }
    }

    // ─── Replication: "<left>,<right>;<seat0>;<seat1>" ───────────────────────

    @Override
    public String networkVisualState() {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> VehiclesAbi.sbg_boat_text(handle(), out, cap));
        } finally {
            Reference.reachabilityFence(this);
        }
    }

    @Override
    public void applyNetworkState(String state) {
        if (state == null) {
            return;
        }
        try (Scratch s = Scratch.open()) {
            called(VehiclesAbi.sbg_boat_read(handle(), s.of(state)));
        }
    }
}
