package com.stonebreak.blocks.farming;

import com.stonebreak.abi.BlocksAbi;
import com.stonebreak.abi.Scratch;

/**
 * Growth stages of planted wheat, in order. A stage's block state is {@code wheat_crop:state=<SBO state>}, which picks
 * its model; each name must match a state in {@code SB_Wheat_Crop.sbo}.
 */
public enum WheatStage {
    SPROUT,
    YOUNG,
    STALKS,
    TALL,
    HEADING,
    RIPE;

    public String toStateString() {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> BlocksAbi.sbg_wheat_state(ordinal(), out, cap));
        }
    }

    /** The stage a block-state string names, or null when it names none. */
    public static WheatStage parse(String state) {
        try (Scratch s = Scratch.open()) {
            int stage = BlocksAbi.sbg_wheat_stage(s.of(state));
            return stage < 0 ? null : values()[stage];
        }
    }
}
