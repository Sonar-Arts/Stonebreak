package com.stonebreak.blocks.palisade;

import com.stonebreak.abi.BlocksAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.GameAbi;
import com.stonebreak.blocks.BlockMeta;
import com.openmason.engine.model.Facing;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Parsed state of a spiked wall (the {@code stonebreak:palisade} block): which way its stakes lean.
 *
 * <p>Format: {@code palisade:facing=<NORTH|SOUTH|EAST|WEST>} — the {@code prefix:key=value;...}
 * convention stairs and stalagmites use. {@code facing} is the direction the points lean TOWARD,
 * so a wall leans away from whoever put it up: a player places it leaning the way they look, and a
 * goblin camp leans its wall out of the cave mouth. Unknown keys are ignored and a missing or
 * foreign string is the authored model (NORTH).
 *
 * <p>Like {@link com.stonebreak.blocks.stairs.StairState}, the canonical string doubles as the
 * stamp cache key: the renderer registers the SBO model turned by each facing's quarter turns under
 * {@link #stateStringFor}. The lean is the wall's front: the model is authored leaning toward -Z (NORTH, the model
 * standard), so a facing's {@link Facing#quarterTurns()} turns it to lean that way.
 */
public record PalisadeState(Facing facing) {

    public static final String STATE_PREFIX = "palisade:";

    public PalisadeState {
        facing = facing == null ? BlockMeta.AUTHORED_FRONT : facing;
    }

    /** True when {@code raw} is a spiked-wall state string. */
    public static boolean isPalisadeState(String raw) {
        return raw != null && raw.startsWith(STATE_PREFIX);
    }

    /** Tolerant of nulls, foreign prefixes and unknown keys: anything unreadable is the authored lean (NORTH). */
    public static PalisadeState parse(String raw) {
        try (Scratch s = Scratch.open()) {
            return new PalisadeState(Facing.ofQuarterTurns(BlocksAbi.sbg_palisade_facing(s.of(raw))));
        }
    }

    /** Leaning along the horizontal direction {@code (dx, dz)}: the placer's look, or out of a camp. */
    public static PalisadeState leaningToward(float dx, float dz) {
        return new PalisadeState(Facing.fromLook(dx, dz));
    }

    /** The spiked wall at a horizontal offset from the cell being placed: its facing, or null when there is none. */
    @FunctionalInterface
    public interface Neighbours {
        Facing facingAt(int dx, int dz);
    }

    /**
     * The facing for a wall placed where {@code neighbours} are: of the four, the one that leans
     * the most stretches to the walls it joins the same way those walls lean them, nearest the
     * placer's look {@code (lookX, lookZ)} among equals. A wall laid along a winding line while
     * the placer looks about keeps one lean down its whole length; with nothing to join it is
     * just {@link #leaningToward}.
     */
    public static PalisadeState placedBeside(float lookX, float lookZ, Neighbours neighbours) {
        int[] around = new int[9];
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                Facing f = dx == 0 && dz == 0 ? null : neighbours.facingAt(dx, dz);
                around[(dx + 1) * 3 + dz + 1] = f == null ? GameAbi.SBG_NONE : f.quarterTurns();
            }
        }
        try (Scratch s = Scratch.open()) {
            return new PalisadeState(Facing.ofQuarterTurns(BlocksAbi.sbg_palisade_beside(lookX, lookZ, s.ints(around))));
        }
    }

    /**
     * Which way a stretch of wall running along {@code (ax, az)} (a side or corner direction) leans
     * in a block with {@code facing}: to the side of the stretch the facing points at, or, for a
     * stretch running along the facing itself, to the facing's clockwise side. It depends on the
     * facing and the direction alone, so two neighbours with the same facing always lean the stretch
     * between them alike. SB_Palisade's multipart pieces are built to this rule (world-semantic: the
     * table names sides, so re-authoring the model to the -Z standard swapped its side names and states,
     * not this rule; the source is the Open Mason project SB_Palisade).
     *
     * @return the lean as an unnormalised {@code {x, z}} direction
     */
    public static int[] leanAlong(Facing facing, int ax, int az) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(8);
            BlocksAbi.sbg_palisade_lean(facing.quarterTurns(), ax, az, out);
            return out.toArray(ValueLayout.JAVA_INT);
        }
    }

    public String toStateString() {
        return stateStringFor(facing);
    }

    /** The state string — and stamp cache key — for a lean. */
    public static String stateStringFor(Facing facing) {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> BlocksAbi.sbg_palisade_state(facing.quarterTurns(), out, cap));
        }
    }
}
