package com.stonebreak.mobs.entities.runes;

import static com.stonebreak.player.PlayerConstants.RUNE_ZONE_CRAWL_SPEED;
import static com.stonebreak.player.PlayerConstants.RUNE_ZONE_SINK_SPEED;

import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.ThingsAbi;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3fc;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * How a held area moves ({@code sbg_crawl}): it sinks until ground is under it, then crawls along the ground toward the spot its caster looks at, up
 * steps of one block and down a few; taller walls and deeper drops stop it, and it slides along them. An area does this by itself; this is for whoever
 * moves one over ground of their own.
 */
public final class ZoneCrawl {

    /** The area rests this far above the ground it lies on. */
    public static final double HOVER = ThingsAbi.SBG_CRAWL_HOVER;

    private ZoneCrawl() {
    }

    /** Moves {@code at} by {@code dt} seconds toward where {@code eye} looks along {@code look} (unit). */
    public static void step(double dt, Vector3d at, Vector3dc eye, Vector3fc look, LightOrbFollow.Solid solid) {
        try (Scratch s = Scratch.open()) {
            MemorySegment to = s.point(at), from = s.point(eye), way = s.floats(look.x(), look.y(), look.z());
            Ground.lend(solid, ask -> ThingsAbi.sbg_crawl(to, dt, from, way, RUNE_ZONE_CRAWL_SPEED, RUNE_ZONE_SINK_SPEED, ask, MemorySegment.NULL));
            at.set(to.getAtIndex(ValueLayout.JAVA_DOUBLE, 0), to.getAtIndex(ValueLayout.JAVA_DOUBLE, 1), to.getAtIndex(ValueLayout.JAVA_DOUBLE, 2));
        }
    }
}
