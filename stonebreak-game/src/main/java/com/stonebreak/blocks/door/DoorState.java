package com.stonebreak.blocks.door;

import com.stonebreak.abi.BlocksAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.BlocksAbi.sbg_door;
import com.stonebreak.blocks.BlockMeta;
import com.openmason.engine.model.Facing;

import java.lang.foreign.MemorySegment;

/**
 * Immutable parsed form of a door block's per-position state string.
 *
 * <p>Format: {@code door:state=<Open|Closed>;facing=<NORTH|SOUTH|EAST|WEST>}
 * — same {@code prefix:key=value;...} convention as the furnace state string.
 * The {@code state} value is the SBO state name (must match the state names
 * authored in {@code SB_Oak_Door.sbo}), which selects the animation clip; the
 * facing is fixed at placement and orients the dynamically drawn model.
 *
 * <p>{@code facing} is the one block {@link Facing}: the way the door's front points. The model is authored to
 * the model standard - front -Z, the closed panel on the cell's -Z (min-Z) edge - with its origin at the cell's
 * min corner (the hinge geometry wants it there), so the renderer turns it about the cell centre: the panel rests
 * on the edge its facing names. Placement points the front at the placer, so the door hugs the opening from their
 * side. Unknown keys are ignored and missing keys fall back to Closed / the authored front.
 */
public record DoorState(String renderState, Facing facing) {

    public static final String STATE_PREFIX = "door:";
    /** SBO state names — must match the states inside the door's .sbo. */
    public static final String OPEN = "Open";
    public static final String CLOSED = "Closed";

    public DoorState {
        renderState = OPEN.equalsIgnoreCase(renderState) ? OPEN : CLOSED;
        facing = facing == null ? BlockMeta.AUTHORED_FRONT : facing;
    }

    /** True when {@code raw} is a door state string. */
    public static boolean isDoorState(String raw) {
        return raw != null && raw.startsWith(STATE_PREFIX);
    }

    /**
     * Parse a raw state string; tolerant of nulls, foreign prefixes and
     * unknown keys — anything unreadable falls back to Closed / the authored front.
     */
    public static DoorState parse(String raw) {
        try (Scratch s = Scratch.open()) {
            MemorySegment door = s.bytes(sbg_door.BYTES);
            BlocksAbi.sbg_door_parse(s.of(raw), door);
            return of(door);
        }
    }

    private static DoorState of(MemorySegment door) {
        return new DoorState(sbg_door.get_open(door) != 0 ? OPEN : CLOSED, Facing.ofQuarterTurns(sbg_door.get_facing(door)));
    }

    /** A {@code sbg_door}. */
    private MemorySegment in(Scratch s) {
        return s.ints(isOpen() ? 1 : 0, facing.quarterTurns());
    }

    public String toStateString() {
        try (Scratch s = Scratch.open()) {
            MemorySegment door = in(s);
            return s.text((out, cap) -> BlocksAbi.sbg_door_state(door, out, cap));
        }
    }

    public boolean isOpen() {
        return OPEN.equals(renderState);
    }

    /** The opposite door state with the same facing. */
    public DoorState toggled() {
        return new DoorState(isOpen() ? CLOSED : OPEN, facing);
    }

    /** Initial state written at placement: closed, front (and panel) toward the placer's edge. */
    public static DoorState placed(double placerX, double placerZ, int cellX, int cellZ) {
        try (Scratch s = Scratch.open()) {
            MemorySegment door = s.bytes(sbg_door.BYTES);
            BlocksAbi.sbg_door_placed(placerX, placerZ, cellX, cellZ, door);
            return of(door);
        }
    }

    /** The model yaw: the facing's quarter turns, in degrees. */
    public float yawDegrees() {
        return 90f * facing.quarterTurns();
    }

    /**
     * Where the corner-origin model's origin goes, relative to the cell's min corner, so that turning it by
     * {@link #yawDegrees()} turns it about the cell centre: {@code C - R(yaw) C}, {@code C = (0.5, 0.5)}.
     */
    public float anchorOffsetX() {
        return anchor()[0];
    }

    /** See {@link #anchorOffsetX()}. */
    public float anchorOffsetZ() {
        return anchor()[1];
    }

    // ---------- model-tied collision ----------

    /**
     * Transform a model-space AABB (from {@code AnimatedBlockShapes} — the
     * geometry posed at this state's clip end pose) into world space: the
     * facing rotation about the model origin, then the cell anchor offset.
     * Exactly the base transform the renderer places the model with, so the
     * box always wraps what is drawn.
     *
     * @param modelBox {@code {minX,minY,minZ,maxX,maxY,maxZ}} in model space
     * @return world-space {@code {minX,minY,minZ,maxX,maxY,maxZ}}
     */
    public float[] modelBoxToWorld(float[] modelBox, int blockX, int blockY, int blockZ) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(24);
            BlocksAbi.sbg_door_box(in(s), s.floats(modelBox), blockX, blockY, blockZ, out);
            return Scratch.floats(out, 6);
        }
    }

    private float[] anchor() {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(8);
            BlocksAbi.sbg_door_anchor(in(s), out);
            return Scratch.floats(out, 2);
        }
    }
}
