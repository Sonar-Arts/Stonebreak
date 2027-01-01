package com.stonebreak.frozen.things;

import com.stonebreak.mobs.entities.runes.*;

import static com.stonebreak.player.PlayerConstants.RUNE_ZONE_CRAWL_SPEED;
import static com.stonebreak.player.PlayerConstants.RUNE_ZONE_SINK_SPEED;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3fc;

/**
 * How a held area moves: it sinks until ground is under it, then crawls along the ground toward the spot its caster
 * looks at, up steps of one block and down drops of {@value #MAX_DROP}; taller walls and deeper drops stop it (it
 * slides along them). Pure, over a solid-block test.
 */
public final class FrozenZoneCrawl {

    /** How far along the caster's look the spot it points at is searched, blocks; past it the area heads that way. */
    static final double REACH = 48.0;
    private static final double LOOK_STEP = 0.25;
    /** The area rests this far above the ground it lies on. */
    public static final double HOVER = 0.05;
    static final int MAX_DROP = 3;
    /** Nearer than this to the spot, it stays. */
    private static final double ARRIVED = 0.05;

    private FrozenZoneCrawl() {
    }

    /** Moves {@code at} by {@code dt} seconds toward where {@code eye} looks along {@code look} (unit). */
    public static void step(double dt, Vector3d at, Vector3dc eye, Vector3fc look, FrozenLightOrbFollow.Solid solid) {
        if (!(dt > 0) || !Double.isFinite(dt)) return;
        if (!solid.at(at.x, at.y - 2 * HOVER, at.z)) {
            sink(dt, at, solid);
            return;
        }
        Vector3d to = pointedAt(eye, look, solid).sub(at);
        double distance = Math.hypot(to.x, to.z);
        if (distance < ARRIVED) return;
        double move = Math.min(RUNE_ZONE_CRAWL_SPEED * dt, distance) / distance;
        double dx = to.x * move, dz = to.z * move;
        if (!slide(at, dx, dz, solid) && !slide(at, dx, 0, solid)) slide(at, 0, dz, solid);
    }

    private static void sink(double dt, Vector3d at, FrozenLightOrbFollow.Solid solid) {
        double y = at.y - RUNE_ZONE_SINK_SPEED * dt;
        for (double top = Math.floor(at.y); top > y - 1; top--) {
            if (solid.at(at.x, top - 0.5, at.z)) {
                at.y = Math.max(y, top + HOVER);
                return;
            }
        }
        at.y = y;
    }

    /** Moves over the ground by {@code (dx, dz)}, following it up or down; false (and no move) when it cannot. */
    private static boolean slide(Vector3d at, double dx, double dz, FrozenLightOrbFollow.Solid solid) {
        if (dx == 0 && dz == 0) return false;
        double x = at.x + dx, z = at.z + dz;
        double feet = Math.floor(at.y);
        double ground;
        if (solid.at(x, feet + 0.5, z)) {
            if (solid.at(x, feet + 1.5, z)) return false; // a wall
            ground = feet + 1;
        } else {
            int drop = 0;
            while (drop <= MAX_DROP && !solid.at(x, feet - drop - 0.5, z)) drop++;
            if (drop > MAX_DROP) return false; // a ledge
            ground = feet - drop;
        }
        at.set(x, ground + HOVER, z);
        return true;
    }

    /** The first solid spot along the look, or the end of its reach. */
    private static Vector3d pointedAt(Vector3dc eye, Vector3fc look, FrozenLightOrbFollow.Solid solid) {
        Vector3d p = new Vector3d(eye);
        for (double d = 0; d < REACH; d += LOOK_STEP) {
            p.add(look.x() * LOOK_STEP, look.y() * LOOK_STEP, look.z() * LOOK_STEP);
            if (solid.at(p.x, p.y, p.z)) break;
        }
        return p;
    }
}
