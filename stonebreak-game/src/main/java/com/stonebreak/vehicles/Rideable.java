package com.stonebreak.vehicles;

import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.VehiclesAbi;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityHost;
import org.joml.Vector3d;

import java.lang.ref.Reference;

/**
 * An {@link Entity} others can sit in. Who sits where, and that they are carried there every tick, is libstonebreak's ({@code stonebreak/vehicles.h}); it
 * asks a vehicle that is not its own where its seats are.
 */
public interface Rideable {

    /** World position of the top of {@code seat}'s bench (what a rider sits on), into {@code dest}. */
    Vector3d seatPosition(int seat, Vector3d dest);

    /** World yaw (degrees, model-forward convention of the vehicle) a rider in {@code seat} faces. */
    float seatYaw(int seat);

    boolean isAlive();

    /**
     * Whether riders are held here against their will (a Dire Vulture's talons). A captive cannot get
     * out, hangs below the seat point rather than sitting on it, and is let go in place, falling.
     * It is what makes a player <em>constrained</em>.
     */
    default boolean isCaptor() {
        return false;
    }

    /** Server: the player a {@linkplain #isCaptor captor} holds, or -1. */
    default int heldPlayer() {
        return -1;
    }

    /** Client: the replicated token ({@link SeatToken}) of who is in {@code seat}. */
    default String seatToken(int seat) {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> VehiclesAbi.sbg_vehicle_name(((Entity) this).handle(), seat, out, cap));
        } finally {
            Reference.reachabilityFence(this);
        }
    }

    /** Client: the server says that {@code token} is in {@code seat}. */
    default void nameSeat(int seat, String token) {
        try (Scratch s = Scratch.open()) {
            EntityHost.check(VehiclesAbi.sbg_vehicle_name_set(((Entity) this).handle(), seat, s.of(token)));
        } finally {
            Reference.reachabilityFence(this);
        }
    }

    /** Gives an entity its seats, when it is made. */
    static <E extends Entity & Rideable> void seats(E vehicle, int count) {
        EntityHost.check(VehiclesAbi.sbg_vehicle_make(vehicle.handle(), count, vehicle.isCaptor() ? 1 : 0));
    }

    /**
     * How far from its captor a captive can be and still be the one it holds; further off, they were
     * moved away by something else (a teleport command) and are free.
     */
    double CAPTIVE_RANGE = VehiclesAbi.SBG_CAPTIVE_RANGE;

    /** Whether {@code (x, y, z)} is out of {@code captor}'s {@link #CAPTIVE_RANGE}. */
    static boolean isBeyond(Rideable captor, double x, double y, double z) {
        try {
            return EntityHost.check(VehiclesAbi.sbg_vehicle_beyond(((Entity) captor).handle(), x, y, z)) != 0;
        } finally {
            Reference.reachabilityFence(captor);
        }
    }
}
