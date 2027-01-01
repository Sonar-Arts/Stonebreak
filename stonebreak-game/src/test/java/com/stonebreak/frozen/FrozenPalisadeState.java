package com.stonebreak.frozen;

import com.stonebreak.blocks.BlockType;

import com.openmason.engine.model.Facing;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public record FrozenPalisadeState(Facing facing) {

    public static final String STATE_PREFIX = "palisade:";

    public FrozenPalisadeState {
        facing = facing == null ? FrozenBlockMeta.AUTHORED_FRONT : facing;
    }

    /** True when {@code raw} is a spiked-wall state string. */
    public static boolean isPalisadeState(String raw) {
        return raw != null && raw.startsWith(STATE_PREFIX);
    }

    /** Tolerant of nulls, foreign prefixes and unknown keys: anything unreadable is the authored lean (NORTH). */
    public static FrozenPalisadeState parse(String raw) {
        Facing facing = FrozenBlockMeta.AUTHORED_FRONT;
        if (isPalisadeState(raw)) {
            for (String pair : raw.substring(STATE_PREFIX.length()).split(";")) {
                int eq = pair.indexOf('=');
                if (eq > 0 && "facing".equals(pair.substring(0, eq).trim())) {
                    facing = Facing.parse(pair.substring(eq + 1), FrozenBlockMeta.AUTHORED_FRONT);
                }
            }
        }
        return new FrozenPalisadeState(facing);
    }

    /** Leaning along the horizontal direction {@code (dx, dz)}: the placer's look, or out of a camp. */
    public static FrozenPalisadeState leaningToward(float dx, float dz) {
        return new FrozenPalisadeState(Facing.fromLook(dx, dz));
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
    public static FrozenPalisadeState placedBeside(float lookX, float lookZ, Neighbours neighbours) {
        java.util.List<int[]> joined = new java.util.ArrayList<>();
        java.util.List<Facing> theirs = new java.util.ArrayList<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                Facing f = (dx == 0 && dz == 0) ? null : neighbours.facingAt(dx, dz);
                // A corner joins only when neither side cell between is a wall (see SB_Palisade's table).
                if (f == null || (dx != 0 && dz != 0
                        && (neighbours.facingAt(dx, 0) != null || neighbours.facingAt(0, dz) != null))) {
                    continue;
                }
                joined.add(new int[]{dx, dz});
                theirs.add(f);
            }
        }
        Facing best = Facing.fromLook(lookX, lookZ);
        int bestScore = -1;
        float bestLook = Float.NEGATIVE_INFINITY;
        for (Facing f : Facing.values()) {
            int score = 0;
            for (int i = 0; i < joined.size(); i++) {
                int[] d = joined.get(i);
                if (java.util.Arrays.equals(leanAlong(f, d[0], d[1]), leanAlong(theirs.get(i), d[0], d[1]))) {
                    score++;
                }
            }
            int[] v = vector(f);
            float look = v[0] * lookX + v[1] * lookZ;
            if (score > bestScore || (score == bestScore && look > bestLook)) {
                best = f;
                bestScore = score;
                bestLook = look;
            }
        }
        return new FrozenPalisadeState(best);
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
        int px = -az;
        int pz = ax; // a perpendicular of the stretch
        int[] f = vector(facing);
        int side = px * f[0] + pz * f[1];
        if (side == 0) {
            int[] cw = {-f[1], f[0]}; // clockwise seen from above: S -> W -> N -> E
            side = px * cw[0] + pz * cw[1];
        }
        return side > 0 ? new int[]{px, pz} : new int[]{-px, -pz};
    }

    private static int[] vector(Facing facing) {
        return new int[]{facing.dx(), facing.dz()};
    }

    public String toStateString() {
        return stateStringFor(facing);
    }

    /** The state string — and stamp cache key — for a lean. */
    public static String stateStringFor(Facing facing) {
        return STATE_PREFIX + "facing=" + facing.name();
    }
}
