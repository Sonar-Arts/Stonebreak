package com.stonebreak.player.sleep;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The client's record of who is asleep in a bed, by player id, as the server announced it
 * ({@code PlayerSleepS2C}). Bodies read it when they pose: a sleeper lies in its bed (the player graph's
 * {@code sleeping} input) turned to the bed's facing. Cleared when the session ends.
 */
public final class Sleepers {

    /** A bed someone sleeps in: its block and the model yaw (degrees) the body lies at. */
    public record Bed(int x, int y, int z, float yaw) {
        /** Where the body's origin goes: the centre of the bed's cell, on its floor. */
        public double centerX() { return x + 0.5; }
        public double centerZ() { return z + 0.5; }
    }

    private static final Map<Integer, Bed> ASLEEP = new ConcurrentHashMap<>();

    private Sleepers() {
    }

    public static void set(int playerId, Bed bed) {
        if (bed == null) {
            ASLEEP.remove(playerId);
        } else {
            ASLEEP.put(playerId, bed);
        }
    }

    /** The bed {@code playerId} sleeps in, or null. */
    public static Bed of(int playerId) {
        return ASLEEP.get(playerId);
    }

    public static void clear() {
        ASLEEP.clear();
    }
}
