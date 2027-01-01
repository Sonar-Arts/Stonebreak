package com.stonebreak.frozen;

import com.stonebreak.blocks.BlockType;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public enum FrozenWheatStage {
    SPROUT("Sprout"),
    YOUNG("Young"),
    STALKS("Stalks"),
    TALL("Tall"),
    HEADING("Heading"),
    RIPE("Ripe");

    private static final String PREFIX = "wheat_crop:state=";

    private final String sboStateName;

    FrozenWheatStage(String sboStateName) {
        this.sboStateName = sboStateName;
    }

    public String toStateString() {
        return PREFIX + sboStateName;
    }

    /** The stage a block-state string names, or null when it names none. */
    public static FrozenWheatStage parse(String state) {
        for (FrozenWheatStage stage : values()) {
            if (stage.toStateString().equals(state)) {
                return stage;
            }
        }
        return null;
    }
}
