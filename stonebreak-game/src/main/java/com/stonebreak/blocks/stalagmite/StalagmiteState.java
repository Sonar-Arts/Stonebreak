package com.stonebreak.blocks.stalagmite;

import com.stonebreak.abi.BlocksAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.BlocksAbi.sbg_stalagmite;
import com.stonebreak.blocks.BlockMeta;
import com.openmason.engine.model.Facing;

import java.lang.foreign.MemorySegment;

/**
 * Parsed state of a stalagmite's anchor cell.
 *
 * <p>Format: {@code stalagmite:size=<1..3>;hanging=<true|false>;facing=<NORTH|SOUTH|EAST|WEST>}
 * — the {@code prefix:key=value;...} convention stairs and doors use. Unknown keys are
 * ignored, and the SBO's own state names ({@code Stalagmite1..3}) still parse as an upright,
 * south-facing stalagmite of that size, as does a missing state (a freshly placed item).
 *
 * <p>Like {@link com.stonebreak.blocks.stairs.StairState}, the canonical string doubles as
 * the stamp cache key: the renderer registers each size's SBO model flipped and rotated under
 * {@link #toStateString()}, so orientation needs no SBO states of its own. {@code facing}
 * reuses the shared {@link Facing} and its quarter turns; the models are authored facing NORTH (-Z, the model
 * standard). A state without a facing is the authored model (NORTH).
 */
public record StalagmiteState(int size, boolean hanging, Facing facing) {

    public static final String STATE_PREFIX = "stalagmite:";
    private static final String SBO_STATE_PREFIX = "Stalagmite";

    public StalagmiteState {
        size = Math.max(1, Math.min(Stalagmite.MAX_SIZE, size));
        facing = facing == null ? BlockMeta.AUTHORED_FRONT : facing;
    }

    public static StalagmiteState parse(String raw) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(sbg_stalagmite.BYTES);
            BlocksAbi.sbg_stalagmite_parse(s.of(raw), out);
            return new StalagmiteState(sbg_stalagmite.get_size(out), sbg_stalagmite.get_hanging(out) != 0,
                    Facing.ofQuarterTurns(sbg_stalagmite.get_facing(out)));
        }
    }

    /** The SBO state whose model this size draws. */
    public String sboStateName() {
        return SBO_STATE_PREFIX + size;
    }

    /** +1 when the stalagmite extends upward from its anchor, −1 when it hangs down. */
    public int direction() {
        return hanging ? -1 : 1;
    }

    public StalagmiteState withSize(int newSize) {
        return new StalagmiteState(newSize, hanging, facing);
    }

    /** A {@code sbg_stalagmite}. */
    MemorySegment in(Scratch s) {
        return s.ints(size, hanging ? 1 : 0, facing.quarterTurns());
    }

    public String toStateString() {
        try (Scratch s = Scratch.open()) {
            MemorySegment stalagmite = in(s);
            return s.text((out, cap) -> BlocksAbi.sbg_stalagmite_state(stalagmite, out, cap));
        }
    }

    /**
     * State written at placement: hanging when the underside of a block was clicked, turned to
     * face the way the placer is looking.
     */
    public static StalagmiteState placed(boolean hanging, float lookX, float lookZ) {
        return new StalagmiteState(1, hanging, Facing.fromLook(lookX, lookZ));
    }
}
