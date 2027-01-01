package com.stonebreak.blocks.blueberrybush;

import com.stonebreak.abi.BlocksAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.BlocksAbi.sbg_bush;

import java.lang.foreign.MemorySegment;

/**
 * Parsed form of a blueberry bush's per-position state string.
 *
 * <p>Format: {@code blueberry_bush:state=<SBO state>;grow=<ticks>}. The {@code state} value is
 * the SBO state name, so {@code BlockRenderState.meshVariantKey} projects the string straight to
 * the stage's baked mesh. {@code grow} is the time left in the stage; it changes every save
 * interval but never affects the mesh. A ripe bush has no timer and omits it.
 *
 * <p>Unknown keys are ignored. A string with the wrong prefix or no readable stage parses to
 * {@code null}.
 */
public record BlueberryBushState(Stage stage, int ticksLeft) {

    public static final String STATE_PREFIX = "blueberry_bush:";
    /** Written for a stage with no timer (Ripe waits for a harvest). */
    public static final int NO_TIMER = -1;

    /**
     * Growth stages in order. Each name must match a state in {@code SB_Blueberry_Bush.sbo}.
     * The first four grow the bush; the last three ripen its berries.
     */
    public enum Stage {
        SPROUT("Sprout"),
        YOUNG("Young"),
        BUSHY("Bushy"),
        MATURE("Mature"),
        BERRIES_UNRIPE("Berries_Unripe"),
        BERRIES_RIPENING("Berries_Ripening"),
        BERRIES_RIPE("Berries_Ripe");

        private final String sboStateName;

        Stage(String sboStateName) {
            this.sboStateName = sboStateName;
        }

        public String sboStateName() {
            return sboStateName;
        }

        /** The stage this one grows into, or {@code null} for Ripe (it waits to be picked). */
        public Stage next() {
            return this == BERRIES_RIPE ? null : values()[ordinal() + 1];
        }

        /** True while the bush itself is still growing (before Mature). */
        public boolean isGrowing() {
            return ordinal() < MATURE.ordinal();
        }

    }

    public BlueberryBushState {
        if (stage == null) {
            throw new IllegalArgumentException("stage");
        }
        ticksLeft = stage.next() == null ? NO_TIMER : Math.max(0, ticksLeft);
    }

    public boolean isRipe() {
        return stage == Stage.BERRIES_RIPE;
    }

    /** Parses a raw state string, or returns {@code null} when it names no bush stage. */
    public static BlueberryBushState parse(String raw) {
        try (Scratch s = Scratch.open()) {
            MemorySegment bush = s.bytes(sbg_bush.BYTES);
            return BlocksAbi.sbg_bush_parse(s.of(raw), bush) == 0 ? null
                    : new BlueberryBushState(Stage.values()[sbg_bush.get_stage(bush)], sbg_bush.get_ticks_left(bush));
        }
    }

    /**
     * The state string the world stores: the stage only. The cubic world keeps block states as ids in a
     * per-world table, so the timer lives in the cube's blob section instead (libstonebreak, {@code growth.cpp}).
     */
    public String toStageString() {
        return text(false);
    }

    public String toStateString() {
        return text(true);
    }

    private String text(boolean withTime) {
        try (Scratch s = Scratch.open()) {
            MemorySegment bush = s.ints(stage.ordinal(), ticksLeft);
            return s.text((out, cap) -> BlocksAbi.sbg_bush_state(bush, withTime ? 1 : 0, out, cap));
        }
    }
}
