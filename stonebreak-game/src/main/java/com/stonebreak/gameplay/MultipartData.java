package com.stonebreak.gameplay;

import java.util.List;
import java.util.Map;

/**
 * A block's neighbour-driven shape ({@code multipart} in an SBO): a list of parts, each one of the
 * SBO's own states, drawn whenever its conditions on the neighbours (six faces, four horizontal
 * diagonals) all hold. A state listed on several parts is drawn once when any of them holds, so a
 * part can be drawn under either of two conditions. A fence is a post
 * with no conditions plus one arm per side ({@code north: tag:stonebreak:fence_connectable}). Rounded
 * leaves are flat faces, edge strips and corner caps keyed on which neighbours are full cubes.
 *
 * <p>The data says nothing about geometry: every part's mesh is an ordinary SBO state, authored
 * like any other. {@code com.stonebreak.blocks.multipart.MultipartShape} compiles this table.
 *
 * @param parts the parts, in draw order; never null, never empty for a stored table
 */
public record MultipartData(List<Part> parts) {

    /**
     * The neighbours a condition can name: the six faces, in the chunk mesher's face order (for
     * those the ordinal is the face index), then the four horizontal diagonals, so a wall can join
     * a neighbour standing on its corner (Diagonal Fences style).
     */
    public enum Side {
        UP(0, 1, 0), DOWN(0, -1, 0), NORTH(0, 0, -1), SOUTH(0, 0, 1), EAST(1, 0, 0), WEST(-1, 0, 0),
        NORTHEAST(1, 0, -1), NORTHWEST(-1, 0, -1), SOUTHEAST(1, 0, 1), SOUTHWEST(-1, 0, 1);

        public final int dx;
        public final int dy;
        public final int dz;

        Side(int dx, int dy, int dz) {
            this.dx = dx;
            this.dy = dy;
            this.dz = dz;
        }
    }

    /** What a condition asks of a neighbour. */
    public enum Test {
        /** The neighbour fills its cell as a cube (the mesher's cube class). */
        FULL_CUBE,
        /** The neighbour is this very block type. */
        SAME,
        /** The neighbour lists {@link Condition#tag()} among its {@code connectTags}. */
        TAG
    }

    /**
     * One test on one neighbour. Written {@code full_cube}, {@code same} or {@code tag:<id>}, with a
     * leading {@code !} to negate.
     *
     * @param test   what to ask
     * @param tag    the tag for {@link Test#TAG}; null otherwise
     * @param negate true to require the test to fail
     */
    public record Condition(Test test, String tag, boolean negate) {
    }

    /**
     * A collision box in cell space: x and z in {@code [0, 1]}, y in {@code [0, 1.5]} (a fence's).
     */
    public record Box(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
    }

    /**
     * One part: an SBO state drawn when every listed side passes its condition. A side not listed
     * matches anything, so a part with no conditions is always drawn.
     *
     * @param state the SBO state whose model this part draws; never blank
     * @param when  per-side conditions; never null
     * @param boxes collision boxes this part adds; never null, may be empty
     */
    public record Part(String state, Map<Side, Condition> when, List<Box> boxes) {
    }
}
