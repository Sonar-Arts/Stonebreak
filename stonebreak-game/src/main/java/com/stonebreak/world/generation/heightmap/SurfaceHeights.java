package com.stonebreak.world.generation.heightmap;

// TODO(native-port): Drop it (and the diffusion HeightMapGenerator's implements clause) when the Java Standard mirror
//   goes.
/**
 * What the cave stack (carvers, 3D density, water guard, cave water table; native since the port)
 * reads from a terrain: a column's surface height and its water level. Implemented by the
 * noise {@link HeightMapGenerator} (Standard) and by the tile-backed height map of the
 * DaedalusTGM-Exp generator, so both worlds carve with this one package.
 *
 * @deprecated Implemented by the Java Standard HeightMapGenerator and the DaedalusTGM-Exp HeightMapGenerator; no caller
 * reads either through it. Part of the Java mirror of the native Standard generator (shapes 1-2; the Java height path
 * is deprecated since 2026-12-01, Cenda required since 2026-12-03).
 */
@Deprecated
public interface SurfaceHeights {

    /** Surface height of the column: the first y above the ground. */
    int generateHeight(int x, int z);

    /** First y that is not water in the column, or {@code WorldConfiguration.NO_WATER}. */
    int waterLevel(int x, int z);
}
