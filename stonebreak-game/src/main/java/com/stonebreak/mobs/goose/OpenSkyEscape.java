package com.stonebreak.mobs.goose;

import com.stonebreak.mobs.entities.ai.nav.AirProbe;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.Arrays;

/**
 * The way out from under cover: a short route through free block cells to the nearest column with
 * open sky above it, for a goose that is under a canopy and wants to be in the air.
 *
 * <p>Neither of a goose's other two navigators can answer this. The air route works in four-block
 * cells, so the inside of a forest is solid to it — a goose under the leaves has no start cell and
 * gets {@code NO_PATH}. The look-ahead and stuck recovery only know "climb", and climbing is the one
 * thing a goose under a canopy cannot do: it presses into the leaves, reverses, is steered straight
 * back, and hangs there. What it needs is to go <em>sideways</em> first, through the gaps between
 * trunks, and that takes a search at block resolution over a small volume.
 *
 * <p>The search is a breadth-first flood over single block cells within {@link #RADIUS} blocks
 * horizontally and a few blocks up and down, so the first goal it reaches is the nearest one in
 * moves. Diagonal steps are allowed only when both orthogonal neighbours are free, so a route never
 * cuts a corner the body would catch on. A goal is a free cell with nothing solid above it; one whose
 * four neighbouring columns are open too is preferred, because a goose climbing out of a one-block
 * hole in the leaves is a goose that clips the edges of it.
 */
final class OpenSkyEscape {

    /** How far out the search looks for open sky, in blocks. Wider than any canopy it is used under. */
    static final int RADIUS = 12;
    /** Cells below the start the route may dip to — under a low branch, or down off a perch. */
    private static final int DOWN = 3;
    /** Cells above the start the route may rise to — up through a gap into a clearing. */
    private static final int UP = 6;

    private static final int SIZE_XZ = RADIUS * 2 + 1;
    private static final int SIZE_Y = DOWN + UP + 1;
    private static final int CELLS = SIZE_XZ * SIZE_XZ * SIZE_Y;

    /** Half-extent of the probe box for "a goose fits in this cell": all of the cell but a sliver. */
    private static final float CELL_PROBE_RADIUS = 0.45f;

    /** Where in a cell the goose's feet go: the body (half a block tall) sits centred in it. */
    private static final double FEET_IN_CELL = 0.25;

    /** How close counts as reaching a waypoint, horizontally and vertically. */
    private static final double WAYPOINT_REACH_XZ = 0.35;
    private static final double WAYPOINT_REACH_Y = 0.4;

    private static final byte UNKNOWN = 0;
    private static final byte FREE = 1;
    private static final byte SOLID = 2;

    /**
     * The flood's working arrays. Shared per thread rather than held per goose: a plan is rare and
     * runs start to finish inside one call, and a flock's worth of geese each carrying the whole
     * search volume would be memory spent on nothing.
     */
    private static final class Search {
        /** Per-cell passability, filled lazily as the flood reaches it. */
        final byte[] cells = new byte[CELLS];
        /** BFS parent of each reached cell, or -1. Also the visited set. */
        final int[] parent = new int[CELLS];
        final int[] queue = new int[CELLS];
        /** Per-column peak (top of the highest solid within scan range), NaN until probed. */
        final double[] columnPeak = new double[SIZE_XZ * SIZE_XZ];
        long originX, originY, originZ;
    }

    private static final ThreadLocal<Search> SEARCH = ThreadLocal.withInitial(Search::new);

    /** The route, as feet positions; x,y,z triples. Sized to the last plan. */
    private double[] route = new double[0];
    private int routeLength;
    private int cursor;

    /**
     * Whether there is something solid above the goose — a canopy, a branch, an overhang. Open sky is
     * nothing solid within the probe's range above the top of the body.
     */
    static boolean isCovered(World world, Vector3dc feet, float bodyHeight) {
        double peak = AirProbe.columnPeak(world, feet.x(), feet.z(), feet.y());
        return peak != Double.NEGATIVE_INFINITY && peak > feet.y() + bodyHeight;
    }

    /**
     * The highest solid top within {@code radius} blocks of a point, or the point's own height when
     * the air around it is clear — how high a goose launching here must lift before it can safely
     * start moving sideways.
     */
    static double localCoverTop(World world, Vector3dc feet, int radius) {
        double top = feet.y();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                double peak = AirProbe.columnPeak(world, feet.x() + dx, feet.z() + dz, feet.y());
                if (peak != Double.NEGATIVE_INFINITY) {
                    top = Math.max(top, peak);
                }
            }
        }
        return top;
    }

    /**
     * Plans a route from {@code feet} to the nearest open sky.
     *
     * @return whether one was found; when not, the goose is shut in within the search volume
     */
    boolean plan(World world, Vector3dc feet) {
        routeLength = 0;
        cursor = 0;
        if (world == null) {
            return false;
        }
        Search s = SEARCH.get();
        s.originX = (long) Math.floor(feet.x()) - RADIUS;
        s.originY = (long) Math.floor(feet.y() + FEET_IN_CELL) - DOWN;
        s.originZ = (long) Math.floor(feet.z()) - RADIUS;
        Arrays.fill(s.cells, UNKNOWN);
        Arrays.fill(s.parent, -1);
        Arrays.fill(s.columnPeak, Double.NaN);
        double scanFromY = feet.y();
        int[] parent = s.parent;
        int[] queue = s.queue;

        int start = index(RADIUS, DOWN, RADIUS);
        parent[start] = start;
        s.cells[start] = FREE; // wherever the goose is, it is there; never refuse to leave it
        int head = 0;
        int tail = 0;
        queue[tail++] = start;
        int fallbackGoal = -1;
        int goal = -1;

        while (head < tail) {
            int cell = queue[head++];
            int x = cell % SIZE_XZ;
            int z = (cell / SIZE_XZ) % SIZE_XZ;
            int y = cell / (SIZE_XZ * SIZE_XZ);

            if (isOpenAbove(s, world, x, y, z, scanFromY)) {
                if (isRoomy(s, world, x, y, z, scanFromY)) {
                    goal = cell;
                    break;
                }
                if (fallbackGoal < 0) {
                    fallbackGoal = cell;
                }
            }

            // Up and down.
            for (int dy = -1; dy <= 1; dy += 2) {
                tail = visit(s, world, cell, x, y + dy, z, tail);
            }
            // The four sides, then the diagonals between free sides.
            for (int d = 0; d < 4; d++) {
                int dx = d == 0 ? 1 : d == 1 ? -1 : 0;
                int dz = d == 2 ? 1 : d == 3 ? -1 : 0;
                tail = visit(s, world, cell, x + dx, y, z + dz, tail);
            }
            for (int dx = -1; dx <= 1; dx += 2) {
                for (int dz = -1; dz <= 1; dz += 2) {
                    if (free(s, world, x + dx, y, z) && free(s, world, x, y, z + dz)) {
                        tail = visit(s, world, cell, x + dx, y, z + dz, tail);
                    }
                }
            }
        }

        if (goal < 0) {
            goal = fallbackGoal;
        }
        if (goal < 0) {
            return false;
        }
        buildRoute(s, goal, start);
        return true;
    }

    /** Whether a planned route has waypoints still to fly. */
    boolean isActive() {
        return cursor < routeLength;
    }

    /** Drops the route. */
    void clear() {
        routeLength = 0;
        cursor = 0;
    }

    /**
     * The waypoint to fly at, advancing past any the goose has already reached. Returns false when
     * the route is finished — the goose is at the open-sky cell.
     */
    boolean target(Vector3dc feet, Vector3d out) {
        while (cursor < routeLength) {
            int at = cursor * 3;
            double dx = route[at] - feet.x();
            double dz = route[at + 2] - feet.z();
            double dy = route[at + 1] - feet.y();
            if (dx * dx + dz * dz <= WAYPOINT_REACH_XZ * WAYPOINT_REACH_XZ && Math.abs(dy) <= WAYPOINT_REACH_Y) {
                cursor++;
                continue;
            }
            out.set(route[at], route[at + 1], route[at + 2]);
            return true;
        }
        return false;
    }

    /** Waypoints in the planned route. For tests and the debug overlay. */
    int routeLength() {
        return routeLength;
    }

    /** The final waypoint — the open-sky cell — written into {@code out}. */
    Vector3d exit(Vector3d out) {
        if (routeLength == 0) {
            return out;
        }
        int at = (routeLength - 1) * 3;
        return out.set(route[at], route[at + 1], route[at + 2]);
    }

    // ── Search ───────────────────────────────────────────────────────────────

    private static int visit(Search s, World world, int from, int x, int y, int z, int tail) {
        if (!inBounds(x, y, z)) {
            return tail;
        }
        int cell = index(x, y, z);
        if (s.parent[cell] >= 0 || !free(s, world, x, y, z)) {
            return tail;
        }
        s.parent[cell] = from;
        s.queue[tail++] = cell;
        return tail;
    }

    private static boolean free(Search s, World world, int x, int y, int z) {
        if (!inBounds(x, y, z)) {
            return false;
        }
        int cell = index(x, y, z);
        byte state = s.cells[cell];
        if (state == UNKNOWN) {
            boolean clear = AirProbe.isClear(world, s.originX + x + 0.5, s.originY + y + 0.5,
                    s.originZ + z + 0.5, CELL_PROBE_RADIUS);
            state = clear ? FREE : SOLID;
            s.cells[cell] = state;
        }
        return state == FREE;
    }

    /** Nothing solid in this cell's column above the cell. */
    private static boolean isOpenAbove(Search s, World world, int x, int y, int z, double scanFromY) {
        if (x < 0 || z < 0 || x >= SIZE_XZ || z >= SIZE_XZ) {
            return false;
        }
        int column = z * SIZE_XZ + x;
        double peak = s.columnPeak[column];
        if (Double.isNaN(peak)) {
            peak = AirProbe.columnPeak(world, s.originX + x + 0.5, s.originZ + z + 0.5, scanFromY);
            s.columnPeak[column] = peak;
        }
        return peak == Double.NEGATIVE_INFINITY || peak <= s.originY + y + 1e-3;
    }

    /** Open above, and so are the four columns beside it: room to climb without clipping an edge. */
    private static boolean isRoomy(Search s, World world, int x, int y, int z, double scanFromY) {
        return isOpenAbove(s, world, x + 1, y, z, scanFromY) && isOpenAbove(s, world, x - 1, y, z, scanFromY)
                && isOpenAbove(s, world, x, y, z + 1, scanFromY) && isOpenAbove(s, world, x, y, z - 1, scanFromY);
    }

    private void buildRoute(Search s, int goal, int start) {
        // Walk parents back from the goal, then reverse into flying order. The start cell is left
        // out: the goose is already in it, and steering to its centre first would be a wasted jink.
        int[] queue = s.queue;
        int length = 0;
        for (int cell = goal; cell != start; cell = s.parent[cell]) {
            queue[length++] = cell;
        }
        route = new double[Math.max(1, length) * 3];
        long originX = s.originX, originY = s.originY, originZ = s.originZ;
        routeLength = length;
        for (int i = 0; i < length; i++) {
            int cell = queue[length - 1 - i];
            int x = cell % SIZE_XZ;
            int z = (cell / SIZE_XZ) % SIZE_XZ;
            int y = cell / (SIZE_XZ * SIZE_XZ);
            route[i * 3] = originX + x + 0.5;
            route[i * 3 + 1] = originY + y + FEET_IN_CELL;
            route[i * 3 + 2] = originZ + z + 0.5;
        }
        if (length == 0) {
            // Open sky right where it stands (only the probe said otherwise); one waypoint on the spot.
            route[0] = originX + RADIUS + 0.5;
            route[1] = originY + DOWN + FEET_IN_CELL;
            route[2] = originZ + RADIUS + 0.5;
            routeLength = 1;
        }
    }

    private static boolean inBounds(int x, int y, int z) {
        return x >= 0 && z >= 0 && y >= 0 && x < SIZE_XZ && z < SIZE_XZ && y < SIZE_Y;
    }

    private static int index(int x, int y, int z) {
        return (y * SIZE_XZ + z) * SIZE_XZ + x;
    }
}
