package com.stonebreak.util;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.ThingsAbi;
import com.stonebreak.world.World;
import com.stonebreak.world.physics.WorldPhysics;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * The cells a drop can begin in, or get out to ({@code sbg_drop_cell}), for tests: in the game only {@code things/drops.cpp} asks. A drop never lies inside
 * of a block (issues #225 and #265): it can be where the physics has nothing in its way, so in air, flowers, water and placed torches, and not in snow or
 * on a tread, however low they are.
 */
public final class DropSpawnResolver {

    private DropSpawnResolver() {
    }

    /**
     * A drop can occupy air or a non-collidable cell (flowers, water, placed torches);
     * never a collidable one. One solidity rule with the drops' landing pass (issue
     * #265), backed by {@code BlockShape.collisionHeight} — the whole-cell form, because
     * the drop would occupy the whole cell; a null block (out of bounds) answers nothing.
     */
    public static boolean isPassable(World world, long x, long y, long z) {
        return world == null || WorldPhysics.of(world).isOpen(x, y, z, WorldPhysics.DROP_MASK);
    }

    /** True when the drop's own cell collides — the drop is embedded inside a block
     *  (trunk, snow, stairs; a snow or stair cell collides at partial height). */
    public static boolean isEmbedded(World world, long x, long y, long z) {
        return world != null && !WorldPhysics.of(world).isOpen(x, y, z, WorldPhysics.DROP_MASK);
    }

    /**
     * Finds the passable cell nearest to {@code preferencePoint} (usually the breaker's
     * position) among the broken cell and its six face-adjacent neighbours. Returns the
     * chosen cell's centre, or null when no candidate is passable — the caller then falls
     * back to the legacy spawn offset (surfacing).
     *
     * <p>Ties in distance resolve in declaration order: the broken cell itself, the four
     * horizontal neighbours, down, then up (surfacing is the last resort per the issue).</p>
     */
    public static Vector3d resolveSpawn(World world, long cellX, long cellY, long cellZ, Vector3dc preferencePoint) {
        return cell(world, cellX, cellY, cellZ, false, preferencePoint);
    }

    /**
     * Escape cell for a drop embedded inside the solid cell {@code (cellX, cellY, cellZ)}.
     * The four horizontal neighbours and down are distance-ordered against
     * {@code preferencePoint} (usually the drop's pre-embedment position), so the drop
     * escapes out the open side nearest where it came from — a drop rising into a trunk
     * from straight below escapes back down, not out an arbitrary side (all four sides
     * tie in distance from a point straight below). Up (surfacing) is tried only when no
     * side or down escape exists — e.g. a fully enclosed cell, which CAN happen (a drop
     * embedded in flat ground below the surface has no side or down escape). Returns the
     * chosen cell's centre, or null when the drop is fully enclosed above too.
     */
    public static Vector3d resolveEscape(World world, long cellX, long cellY, long cellZ, Vector3dc preferencePoint) {
        return cell(world, cellX, cellY, cellZ, true, preferencePoint);
    }

    private static Vector3d cell(World world, long x, long y, long z, boolean inside, Vector3dc near) {
        MemorySegment physics = world == null ? MemorySegment.NULL : WorldPhysics.of(world).engine().nativeHandle();
        try (Scratch s = Scratch.open()) {
            MemorySegment cell = s.bytes(24), out = s.bytes(24);
            cell.setAtIndex(ValueLayout.JAVA_LONG, 0, x);
            cell.setAtIndex(ValueLayout.JAVA_LONG, 1, y);
            cell.setAtIndex(ValueLayout.JAVA_LONG, 2, z);
            if (GameLibrary.check(ThingsAbi.sbg_drop_cell(physics, cell, inside ? 1 : 0, near == null ? MemorySegment.NULL : s.point(near), out)) == 0) return null;
            return new Vector3d(out.getAtIndex(ValueLayout.JAVA_DOUBLE, 0), out.getAtIndex(ValueLayout.JAVA_DOUBLE, 1), out.getAtIndex(ValueLayout.JAVA_DOUBLE, 2));
        }
    }
}
