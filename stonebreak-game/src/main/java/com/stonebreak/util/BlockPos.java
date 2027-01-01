package com.stonebreak.util;

/**
 * Immutable block position in 3D space.
 * Used for tracking block coordinates in world space.
 */
public record BlockPos(int x, int y, int z) {

    /** Bottom up, then along z, then along x: how the world walks what it keeps by position. The port keeps it (#480). */
    public static final java.util.Comparator<BlockPos> ORDER =
        java.util.Comparator.comparingInt(BlockPos::y).thenComparingInt(BlockPos::z).thenComparingInt(BlockPos::x);

    /**
     * Creates a new BlockPos offset from this position.
     */
    public BlockPos offset(int dx, int dy, int dz) {
        return new BlockPos(x + dx, y + dy, z + dz);
    }
}
