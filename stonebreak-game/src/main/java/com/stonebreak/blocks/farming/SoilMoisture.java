package com.stonebreak.blocks.farming;

/**
 * How far water has soaked into tilled dirt, in order. The block state {@code tilled_dirt:state=<SBO state>} picks the
 * look, so what the player sees is what the wheat on it gets; each name must match a state in {@code SB_Tilled_Dirt.sbo}.
 * Only {@link #WET} soil makes wheat grow faster.
 */
public enum SoilMoisture {
    DRY("Dry"),
    DAMP("Damp"),
    MOIST("Moist"),
    WET("Wet");

    private final String state;

    SoilMoisture(String sboStateName) {
        this.state = "tilled_dirt:state=" + sboStateName;
    }

    public String toStateString() {
        return state;
    }

    /** The moisture a block-state string names; dry when it names none. */
    public static SoilMoisture parse(String state) {
        for (SoilMoisture m : values()) {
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
