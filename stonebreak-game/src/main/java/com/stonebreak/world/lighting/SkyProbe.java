package com.stonebreak.world.lighting;

import com.stonebreak.world.World;

/** Sky light at a point, for what is not terrain (terrain has it baked into its meshes). */
public final class SkyProbe {

    /** What reaches a point under cover. */
    private static final float COVERED = 0.5f;

    private SkyProbe() {
    }

    /** 1 where the sky is open above the point (or there is no world), else {@link #COVERED}. */
    public static float at(World world, double x, double y, double z) {
        return world == null || !covered(world, x, y, z) ? 1f : COVERED;
    }

    /** Whether a block that stops sky light lies above the cell of the point, or in it. */
    public static boolean covered(World world, double x, double y, double z) {
        return Math.floor(y) < world.surfaceY((long) Math.floor(x), (long) Math.floor(z));
    }
}
