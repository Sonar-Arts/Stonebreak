package com.stonebreak.mobs.goblin.pack;

import com.openmason.engine.nav.NavWorld;
import com.stonebreak.mobs.entities.ai.nav.NavProfiles;
import com.stonebreak.mobs.goblin.Goblin;
import com.stonebreak.mobs.goblin.camp.CampWalker;
import com.stonebreak.world.World;
import org.joml.Vector3dc;
import org.joml.Vector3i;

import java.util.HashMap;
import java.util.Map;

/**
 * What it costs a goblin to walk to things round it: one uniform-cost flood of the engine's own
 * ground moves ({@link CampWalker}, Open Mason {@code cn_reach_ground}), read for as many targets as
 * the pack is choosing between. Ranks prey by the walk, not the crow's flight — a sheep across a
 * ravine is far, however near it looks — and tells the pack outright which prey it cannot reach,
 * instead of finding out by chasing it.
 */
final class PathCosts {

    private record Cell(int x, int y, int z) {
    }

    private final Map<Cell, Float> costs;
    /** The flood reached every cell in its radius: a target it did not find is unreachable. */
    private final boolean exhaustive;

    private PathCosts(Map<Cell, Float> costs, boolean exhaustive) {
        this.costs = costs;
        this.exhaustive = exhaustive;
    }

    /**
     * Floods from where {@code from} stands, {@code radius} columns round it, at most
     * {@code maxCells} cells; {@code null} when there is no world to walk (tests, client shadows).
     */
    static PathCosts around(Goblin from, int radius, int maxCells) {
        World world = from.getWorld();
        if (world == null || world.isRenderOnly()) {
            return null;
        }
        Vector3dc at = from.getPosition();
        Vector3i feet = new Vector3i((int) Math.floor(at.x()), (int) Math.floor(at.y()), (int) Math.floor(at.z()));
        NavWorld.Reach reach = CampWalker.of(world, NavProfiles.forEntity(from)).reach(feet, radius, maxCells);
        if (reach.count() == 0) {
            return null; // no service yet, or nowhere to stand: say nothing rather than "unreachable"
        }
        Map<Cell, Float> costs = new HashMap<>(reach.count() * 2);
        for (int i = 0; i < reach.count(); i++) {
            costs.put(new Cell(Math.toIntExact(reach.x(i)), Math.toIntExact(reach.y(i)), Math.toIntExact(reach.z(i))),
                    reach.cost(i));
        }
        return new PathCosts(costs, reach.count() < maxCells);
    }

    /** The walk to {@code p} (its cell, or the one under or over it), or {@code null} when the flood never got there. */
    Float costTo(Vector3dc p) {
        int x = (int) Math.floor(p.x());
        int y = (int) Math.floor(p.y());
        int z = (int) Math.floor(p.z());
        Float c = costs.get(new Cell(x, y, z));
        if (c == null) {
            c = costs.get(new Cell(x, y - 1, z));
        }
        if (c == null) {
            c = costs.get(new Cell(x, y + 1, z));
        }
        return c;
    }

    /** Whether nothing walks to {@code p}: the flood covered its whole radius and never got there. */
    boolean unreachable(Vector3dc p) {
        return exhaustive && costTo(p) == null;
    }

    /** How much further the walk to {@code p} is than the straight line from {@code from}; 0 when unknown. */
    float detour(Vector3dc from, Vector3dc p) {
        Float c = costTo(p);
        if (c == null) {
            return 0.0f;
        }
        double dx = p.x() - from.x();
        double dz = p.z() - from.z();
        return Math.max(0.0f, c - (float) Math.sqrt(dx * dx + dz * dz));
    }
}
