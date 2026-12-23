package com.stonebreak.vehicles;

import org.joml.Vector3d;

/**
 * An entity others can sit in. Seats are fixed points on the vehicle; whoever sits in one is
 * carried to it every tick ({@link RiderSystem}) and skips its own movement.
 */
public interface Rideable {

    int seatCount();

    /** World position of the top of {@code seat}'s bench (what a rider sits on), into {@code dest}. */
    Vector3d seatPosition(int seat, Vector3d dest);

    /** World yaw (degrees, model-forward convention of the vehicle) a rider in {@code seat} faces. */
    float seatYaw(int seat);

    boolean isAlive();

    /** Client: the replicated token ({@link SeatToken}) of who is in {@code seat}. */
    String seatToken(int seat);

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

    /**
     * How far from its captor a captive can be and still be the one it holds; further off, they were
     * moved away by something else (a teleport command) and are free.
     */
    double CAPTIVE_RANGE = 32.0;

    /** Whether {@code (x, y, z)} is out of {@code captor}'s {@link #CAPTIVE_RANGE}. */
    static boolean isBeyond(Rideable captor, double x, double y, double z) {
        return captor.seatPosition(0, new Vector3d()).distanceSquared(x, y, z) > CAPTIVE_RANGE * CAPTIVE_RANGE;
    }

    /** The seat of {@code vehicle} whose replicated token names player {@code playerId}, or -1. */
    static int seatNaming(Rideable vehicle, int playerId) {
        if (playerId < 0) {
            return -1;
        }
        for (int seat = 0; seat < vehicle.seatCount(); seat++) {
            if (SeatToken.playerId(vehicle.seatToken(seat)) == playerId) {
                return seat;
            }
        }
        return -1;
    }
}
