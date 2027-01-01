package com.stonebreak.frozen;

import com.stonebreak.blocks.BlockType;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public enum FrozenSoilMoisture {
    DRY("Dry"),
    DAMP("Damp"),
    MOIST("Moist"),
    WET("Wet");

    private final String state;

    FrozenSoilMoisture(String sboStateName) {
        this.state = "tilled_dirt:state=" + sboStateName;
    }

    public String toStateString() {
        return state;
    }

    /** The moisture a block-state string names; dry when it names none. */
    public static FrozenSoilMoisture parse(String state) {
        for (FrozenSoilMoisture m : values()) {
            if (m.state.equals(state)) {
                return m;
            }
        }
        return DRY;
    }

    public static boolean isWet(String state) {
        return WET.state.equals(state);
    }
}
