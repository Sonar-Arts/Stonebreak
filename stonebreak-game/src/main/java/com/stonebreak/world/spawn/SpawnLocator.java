package com.stonebreak.world.spawn;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.GenerationAbi;
import com.stonebreak.abi.GenerationAbi.sbg_spawn_place;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.GameContent;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.function.BiFunction;

/**
 * Where players begin ({@code sbg_spawn_search}, {@code stonebreak/generation.h}): dry land with more land on all sides, near the middle of the
 * world or as far out as it takes, for the middle may be open ocean. It is found on the land as the generator makes it; once the place is loaded
 * {@link #acceptIfSafeSurface} looks at the real blocks, which a ravine or a sinkhole may have cut out (#250).
 */
public final class SpawnLocator {

    /** {@link #resolveStandingY} found nothing to stand on (any y is a valid answer otherwise). */
    public static final long NO_STAND = GenerationAbi.SBG_NO_STAND;

    private final World world;
    /** {@code sbg_spawn_search*}; the same seed looks in the same places. */
    private final MemorySegment search;

    public SpawnLocator(World world) {
        this.world = world;
        MemorySegment made = GenerationAbi.sbg_spawn_search_create(world.getSeed(), 0);
        if (made.equals(MemorySegment.NULL)) throw new IllegalStateException(GameLibrary.error());
        search = made.reinterpret(Arena.ofAuto(), GenerationAbi::sbg_spawn_search_destroy);
    }

    /** The next candidate, standing on its surface. Its real blocks are checked by {@link #acceptIfSafeSurface} once loaded. */
    public Vector3d findSafeSurfaceSpawn() {
        try (Scratch s = Scratch.open()) {
            MemorySegment place = s.bytes(sbg_spawn_place.BYTES);
            boolean found = Land.lend(world, land -> GameLibrary.check(GenerationAbi.sbg_spawn_search_next(search, land, place))) != 0;
            Vector3d at = new Vector3d(sbg_spawn_place.get_x(place), sbg_spawn_place.get_y(place), sbg_spawn_place.get_z(place));
            if (found) {
                System.out.println("[SPAWN] Selected safe surface spawn (" + sbg_spawn_place.get_x(place) + ", " + sbg_spawn_place.get_y(place) + ", "
                    + sbg_spawn_place.get_z(place) + "), search radius " + sbg_spawn_place.get_radius(place) + ", attempt " + sbg_spawn_place.get_attempt(place));
            } else {
                System.err.println("[SPAWN] No land surface found within " + sbg_spawn_place.get_attempt(place) + " attempts; falling back to " + at);
            }
            return at;
        }
    }

    /**
     * The highest y at or below {@code startY} with ground under it and two cells of air, in the blocks that are loaded; {@link #NO_STAND} when
     * there is none within 384 blocks.
     */
    public static long resolveStandingY(World world, long x, long z, long startY) {
        return Land.lend(world, land -> GenerationAbi.sbg_stand_below(GameContent.handle(), land, x, z, startY));
    }

    /**
     * The exact place to stand in the column of a loaded {@code candidate}, or null when it has been carved into a pit well below the land as it was
     * made, or is under water.
     */
    public static Vector3d acceptIfSafeSurface(World world, Vector3dc candidate) {
        return spot(world, (land, out) -> GenerationAbi.sbg_spawn_accept(GameContent.handle(), land, candidate.x(), candidate.y(), candidate.z(), out));
    }

    /**
     * The column nearest to {@code (x,z)}, itself first, that {@link #acceptIfSafeSurface} accepts. Only loaded cubes are looked at, so
     * {@code radius} should stay inside the pre-generated spawn area. Null if nothing within it qualifies.
     */
    public static Vector3d nearestSafeSurface(World world, long x, long z, int radius) {
        return spot(world, (land, out) -> GenerationAbi.sbg_spawn_nearest(GameContent.handle(), land, x, z, radius, out));
    }

    /** What a call over {@code world} puts into its {@code double[3]}; null when it returns 0. */
    public static Vector3d spot(World world, BiFunction<MemorySegment, MemorySegment, Integer> call) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(3 * Double.BYTES);
            if (Land.lend(world, land -> GameLibrary.check(call.apply(land, out))) == 0) return null;
            return new Vector3d(out.getAtIndex(java.lang.foreign.ValueLayout.JAVA_DOUBLE, 0), out.getAtIndex(java.lang.foreign.ValueLayout.JAVA_DOUBLE, 1),
                out.getAtIndex(java.lang.foreign.ValueLayout.JAVA_DOUBLE, 2));
        }
    }
}
