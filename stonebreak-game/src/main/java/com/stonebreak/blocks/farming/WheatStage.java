package com.stonebreak.blocks.farming;

/**
 * Growth stages of planted wheat, in order. A stage's block state is {@code wheat_crop:state=<SBO state>}, which picks
 * its model; each name must match a state in {@code SB_Wheat_Crop.sbo}.
 */
public enum WheatStage {
    SPROUT("Sprout"),
    YOUNG("Young"),
    STALKS("Stalks"),
    TALL("Tall"),
    HEADING("Heading"),
    RIPE("Ripe");

    private static final String PREFIX = "wheat_crop:state=";

    private final String sboStateName;

    WheatStage(String sboStateName) {
        this.sboStateName = sboStateName;
    }

    public String toStateString() {
        return PREFIX + sboStateName;
    }

    /** The stage a block-state string names, or null when it names none. */
    public static WheatStage parse(String state) {
        for (WheatStage stage : values()) {
            if (stage.toStateString().equals(state)) {
                return stage;
            }
        }
        return null;
    }
}
