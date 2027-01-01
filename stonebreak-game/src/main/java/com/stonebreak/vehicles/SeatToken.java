package com.stonebreak.vehicles;

import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.VehiclesAbi;

/**
 * Wire form of who sits in a replicated seat: {@code "-"} empty, {@code "p<playerId>"} a player,
 * {@code "e<networkId>"} a replicated entity (a mob).
 */
public final class SeatToken {

    public static final String EMPTY = "-";

    private SeatToken() {
        throw new UnsupportedOperationException("Utility class");
    }

    public static String player(int playerId) {
        return write(VehiclesAbi.SBG_SEAT_PLAYER, playerId);
    }

    public static String entity(int networkId) {
        return write(VehiclesAbi.SBG_SEAT_ENTITY, networkId);
    }

    private static String write(int kind, int number) {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> VehiclesAbi.sbg_seat_name_write(kind, number, out, cap));
        }
    }
}
