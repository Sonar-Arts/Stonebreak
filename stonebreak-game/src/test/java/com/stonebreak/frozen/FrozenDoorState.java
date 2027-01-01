package com.stonebreak.frozen;

import com.stonebreak.blocks.BlockType;

import com.openmason.engine.model.Facing;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public record FrozenDoorState(String renderState, Facing facing) {

    public static final String STATE_PREFIX = "door:";
    /** SBO state names — must match the states inside the door's .sbo. */
    public static final String OPEN = "Open";
    public static final String CLOSED = "Closed";

    /** The pivot a door turns about: the cell's vertical centre axis, in the corner-origin model's space. */
    private static final float CELL_CENTRE = 0.5f;

    public FrozenDoorState {
        renderState = OPEN.equalsIgnoreCase(renderState) ? OPEN : CLOSED;
        facing = facing == null ? FrozenBlockMeta.AUTHORED_FRONT : facing;
    }

    /** True when {@code raw} is a door state string. */
    public static boolean isDoorState(String raw) {
        return raw != null && raw.startsWith(STATE_PREFIX);
    }

    /**
     * Parse a raw state string; tolerant of nulls, foreign prefixes and
     * unknown keys — anything unreadable falls back to Closed / the authored front.
     */
    public static FrozenDoorState parse(String raw) {
        String state = CLOSED;
        Facing facing = FrozenBlockMeta.AUTHORED_FRONT;
        if (isDoorState(raw)) {
            for (String pair : raw.substring(STATE_PREFIX.length()).split(";")) {
                int eq = pair.indexOf('=');
                if (eq <= 0) continue;
                String key = pair.substring(0, eq).trim();
                String value = pair.substring(eq + 1).trim();
                switch (key) {
                    case "state" -> state = value;
                    case "facing" -> facing = Facing.parse(value, FrozenBlockMeta.AUTHORED_FRONT);
                    default -> { /* forward-compat: ignore unknown keys */ }
                }
            }
        }
        return new FrozenDoorState(state, facing);
    }

    public String toStateString() {
        return STATE_PREFIX + "state=" + renderState + ";facing=" + facing.name();
    }

    public boolean isOpen() {
        return OPEN.equals(renderState);
    }

    /** The opposite door state with the same facing. */
    public FrozenDoorState toggled() {
        return new FrozenDoorState(isOpen() ? CLOSED : OPEN, facing);
    }

    /** Initial state written at placement: closed, front (and panel) toward the placer's edge. */
    public static FrozenDoorState placed(double placerX, double placerZ, int cellX, int cellZ) {
        return new FrozenDoorState(CLOSED, Facing.fromLook((float) (placerX - (cellX + 0.5)), (float) (placerZ - (cellZ + 0.5))));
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
        return CELL_CENTRE - turn(CELL_CENTRE, CELL_CENTRE)[0];
    }

    /** See {@link #anchorOffsetX()}. */
    public float anchorOffsetZ() {
        return CELL_CENTRE - turn(CELL_CENTRE, CELL_CENTRE)[1];
    }

    // ---------- model-tied collision ----------

    /**
     * Transform a model-space AABB (from {@code FrozenAnimatedBlockShapes} — the
     * geometry posed at this state's clip end pose) into world space: the
     * facing rotation about the model origin, then the cell anchor offset.
     * Exactly the base transform the renderer places the model with, so the
     * box always wraps what is drawn.
     *
     * @param modelBox {@code {minX,minY,minZ,maxX,maxY,maxZ}} in model space
     * @return world-space {@code {minX,minY,minZ,maxX,maxY,maxZ}}
     */
    public float[] modelBoxToWorld(float[] modelBox, int blockX, int blockY, int blockZ) {
        float[] a = turn(modelBox[0], modelBox[2]);
        float[] b = turn(modelBox[3], modelBox[5]);
        float baseX = blockX + anchorOffsetX();
        float baseZ = blockZ + anchorOffsetZ();
        return new float[]{
                baseX + Math.min(a[0], b[0]), blockY + modelBox[1], baseZ + Math.min(a[1], b[1]),
                baseX + Math.max(a[0], b[0]), blockY + modelBox[4], baseZ + Math.max(a[1], b[1])
        };
    }

    /** A model-space (x, z) turned by the facing's quarter turns (JOML rotateY: one turn takes (x, z) to (z, -x)). */
    private float[] turn(float x, float z) {
        return switch (facing.quarterTurns()) {
            case 1 -> new float[]{z, -x};
            case 2 -> new float[]{-x, -z};
            case 3 -> new float[]{-z, x};
            default -> new float[]{x, z};
        };
    }
}
