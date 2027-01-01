package com.stonebreak.world.weather;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.WeatherAbi;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Where precipitation lands, read from the native surface tracker (never waits on terrain generation):
 * the height rain stops at, and whether it is snow. The world is asked here, and libstonebreak says what follows ({@code sbg_surface_*}).
 *
 * <p>Rain stops at the column's TOP ({@link World#topY}: first free y above the topmost non-air
 * block): on water surfaces rather than lake beds, on ice, on canopies and roofs. The tracker answers
 * for never-generated columns too (the generator's guess), so a column whose top cell is not
 * actually known yet ({@link World#isKnown}: its cube is neither loaded nor known air) is
 * {@link #UNKNOWN} — callers fall back to their own default rather than trusting a guess.
 */
public final class WeatherSurface {

    /** Returned by {@link #groundY} when the column's top cell isn't known. */
    public static final int UNKNOWN = WeatherAbi.SBG_SURFACE_UNKNOWN;

    private WeatherSurface() {}

    /**
     * First open block above the column's topmost non-air block (water, ice, leaves and snow layers
     * included), clamped into the world's [MIN_Y, MAX_Y], or {@link #UNKNOWN}.
     */
    public static int groundY(World world, long x, long z) {
        long top = world.topY(x, z);
        return WeatherAbi.sbg_surface_ground(top, world.isKnown(x, Math.max(WorldConfiguration.MIN_Y + 1, top) - 1, z) ? 1 : 0);
    }

    /**
     * {@link #groundY}, or, where the column's top cell is not loaded, the surface tracker's estimate
     * ({@link World#topY}: what the column held when last seen, else the generator's guess). Used where an
     * unknown column must still count as covered: underground in a cave whose surface lies above the loaded
     * cubes (LOD only up there) the column is NOT open sky. {@link #UNKNOWN} only for a closed world.
     */
    public static int estimatedGroundY(World world, long x, long z) {
        return world.isClosed() ? groundY(world, x, z) : WeatherAbi.sbg_surface_ground(world.topY(x, z), 1);
    }

    /**
     * Blocks of world above height {@code y} in column (x, z) by {@link #estimatedGroundY} (0 when the column
     * is open above {@code y}, or unknown): how deep under cover something at {@code y} is.
     */
    public static double coverAbove(World world, long x, long z, double y) {
        return WeatherAbi.sbg_surface_cover(estimatedGroundY(world, x, z), y);
    }

    /**
     * How deep under ground height {@code y} is around (x, z): the MEDIAN {@link #coverAbove} of the column there and
     * eight around it. One column alone lies in a big cave: under a skylight or a
     * carved opening the camera's own column is open, yet the cave around it is not. The median keeps a cave under a
     * hole buried and a spot under a single tree or overhang in the open.
     */
    public static double coverAround(World world, double x, double y, double z) {
        int count = WeatherAbi.SBG_SURFACE_AROUND;
        try (Scratch s = Scratch.open()) {
            MemorySegment columns = s.bytes(16L * count), grounds = s.bytes(4L * count);
            WeatherAbi.sbg_surface_around(x, z, columns);
            for (int i = 0; i < count; i++) {
                grounds.setAtIndex(ValueLayout.JAVA_INT, i, estimatedGroundY(world, columns.getAtIndex(ValueLayout.JAVA_LONG, 2L * i),
                        columns.getAtIndex(ValueLayout.JAVA_LONG, 2L * i + 1)));
            }
            return WeatherAbi.sbg_surface_cover_around(grounds, y);
        }
    }

    /** Snow falls on snow and ice: the top block, or a snow layer lying on it. */
    public static boolean isSnow(World world, long x, long z) {
        int ground = groundY(world, x, z);
        if (ground == UNKNOWN || ground <= WorldConfiguration.MIN_Y) return false;
        BlockType surface = world.getBlockAt(x, ground - 1, z);
        return surface != null && GameLibrary.check(WeatherAbi.sbg_surface_snows(GameContent.handle(), surface.getId())) != 0;
    }
}
