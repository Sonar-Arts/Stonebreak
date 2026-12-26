package com.stonebreak.mobs.bass;

import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * A fish's way through the water when it cannot simply swim straight: round the banks, either to a place or
 * as far as it can get from one. Kept up to date as both ends move.
 */
final class WaterRoute {

    /** How far each way the water is searched, and the most of its blocks. */
    private static final int REACH = 16;
    private static final int SPAN = REACH * 2 + 1;
    private static final int MAX_CELLS = 3000;
    private static final int[][] STEPS = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}};
    private static final int UNSEEN = -2;
    private static final int START = -1;

    /** Getting away, it keeps at least this far from the threat, or as far as it is already. */
    private static final double KEEP_CLEAR = 2.5;
    /** A place this near the middle of a block is in it, or as good as. */
    private static final double ARRIVED = 0.9;
    private static final float REPLAN_SECONDS = 0.75f;
    /** How many blocks along the route are looked at for one it can swim straight to. */
    private static final int LOOK_ALONG = 10;

    private List<Vector3d> route = List.of();
    private int at;
    private float age = REPLAN_SECONDS;

    /** Drops the way it was going: it has moved on without it, and the next starts from where it is then. */
    void forget() {
        route = List.of();
        age = REPLAN_SECONDS;
    }

    /** Where to swim now to get as far as it can from {@code threat}, or null when it is there. */
    Vector3d awayFrom(Bass fish, Vector3dc threat, float deltaTime) {
        return next(fish, threat, true, deltaTime);
    }

    /** Where to swim now to get to {@code place}, or null when it is as near as it can get. */
    Vector3d to(Bass fish, Vector3dc place, float deltaTime) {
        return next(fish, place, false, deltaTime);
    }

    private Vector3d next(Bass fish, Vector3dc anchor, boolean away, float deltaTime) {
        age += deltaTime;
        boolean finished = !route.isEmpty() && at >= route.size();
        if (age >= REPLAN_SECONDS || finished) {
            route = find(fish, anchor, away);
            at = 0;
            age = 0f;
        }
        for (int i = Math.min(route.size(), at + LOOK_ALONG) - 1; i > at; i--) {
            if (fish.canSwimTo(route.get(i))) {
                at = i;
                break;
            }
        }
        if (at < route.size() && fish.getPosition().distance(route.get(at)) < 0.4) {
            at++;
        }
        return at < route.size() ? new Vector3d(route.get(at)) : null;
    }

    /** Places for the fish's feet, block by block from where it is; empty when nowhere is better. */
    private static List<Vector3d> find(Bass fish, Vector3dc anchor, boolean away) {
        Vector3d middle = fish.middle();
        SwimSpace water = SwimSpace.around(fish.getWorld(), middle.x, middle.y, middle.z);
        double x0 = Math.floor(middle.x) + 0.5;
        double y0 = Math.floor(middle.y) + 0.5;
        double z0 = Math.floor(middle.z) + 0.5;
        double startDistance = anchor.distance(x0, y0, z0);
        double clear = away ? Math.min(KEEP_CLEAR, startDistance) : 0.0;

        int[] cameFrom = new int[SPAN * SPAN * SPAN];
        Arrays.fill(cameFrom, UNSEEN);
        int[] queue = new int[MAX_CELLS];
        int start = index(REACH, REACH, REACH);
        cameFrom[start] = START;
        queue[0] = start;
        int found = 1;
        int best = start;
        double bestDistance = startDistance;
        for (int next = 0; next < found && (away || bestDistance > ARRIVED); next++) {
            int cell = queue[next];
            int cx = cell / (SPAN * SPAN);
            int cy = cell / SPAN % SPAN;
            int cz = cell % SPAN;
            for (int[] step : STEPS) {
                int nx = cx + step[0];
                int ny = cy + step[1];
                int nz = cz + step[2];
                if (found == MAX_CELLS || nx < 0 || ny < 0 || nz < 0 || nx >= SPAN || ny >= SPAN || nz >= SPAN) {
                    continue;
                }
                int neighbour = index(nx, ny, nz);
                double x = x0 + nx - REACH;
                double y = y0 + ny - REACH;
                double z = z0 + nz - REACH;
                double distance = anchor.distance(x, y, z);
                if (cameFrom[neighbour] != UNSEEN || distance < clear || !water.open(x, y, z)) {
                    continue;
                }
                cameFrom[neighbour] = cell;
                queue[found++] = neighbour;
                if (away ? distance > bestDistance : distance < bestDistance) {
                    best = neighbour;
                    bestDistance = distance;
                }
            }
        }
        List<Vector3d> route = new ArrayList<>();
        // The middle of its own block comes first: from there the next is always clear.
        for (int cell = best; best != start && cell != START; cell = cameFrom[cell]) {
            route.add(new Vector3d(x0 + cell / (SPAN * SPAN) - REACH,
                    y0 + cell / SPAN % SPAN - REACH - fish.getHeight() * 0.5, z0 + cell % SPAN - REACH));
        }
        Collections.reverse(route);
        return route;
    }

    private static int index(int x, int y, int z) {
        return (x * SPAN + y) * SPAN + z;
    }
}
