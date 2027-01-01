package com.stonebreak.blocks.farming;

import com.stonebreak.abi.BlocksAbi;
import com.stonebreak.abi.Scratch;

/**
 * How far water has soaked into tilled dirt, in order. The block state {@code tilled_dirt:state=<SBO state>} picks the
 * look, so what the player sees is what the wheat on it gets; each name must match a state in {@code SB_Tilled_Dirt.sbo}.
 * Only {@link #WET} soil makes wheat grow faster.
 */
public enum SoilMoisture {
    DRY,
    DAMP,
    MOIST,
    WET;

    public String toStateString() {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> BlocksAbi.sbg_soil_state(ordinal(), out, cap));
        }
    }

    /** The moisture a block-state string names; dry when it names none. */
    public static SoilMoisture parse(String state) {
        try (Scratch s = Scratch.open()) {
            return values()[BlocksAbi.sbg_soil_moisture(s.of(state))];
        }
    }

    public static boolean isWet(String state) {
        return parse(state) == WET;
    }
}
