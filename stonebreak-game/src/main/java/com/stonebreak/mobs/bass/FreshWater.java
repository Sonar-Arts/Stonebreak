package com.stonebreak.mobs.bass;

import com.stonebreak.world.World;
import com.stonebreak.world.generation.TerrainGenerator;
import com.stonebreak.world.generation.biomes.BiomeType;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Vector3d;

/**
 * Where bass live: the lakes and rivers the world was made with. Not the sea or its frozen edge, not
 * water a player poured, and nothing too small or too shallow to swim in.
 */
public final class FreshWater {

    /** Least depth, in blocks. */
    static final int MIN_DEPTH = 2;
    /** Of the columns within {@link #REACH} each way, at least this many must be water at the same level. */
    static final int MIN_AREA = 24;
    private static final int REACH = 4;
    /** How far off the sea must be, so that none spawn in a river's mouth. */
    private static final int SEA_DISTANCE = 12;
    private static final int[][] SEA_PROBES =
            {{0, 0}, {SEA_DISTANCE, 0}, {-SEA_DISTANCE, 0}, {0, SEA_DISTANCE}, {0, -SEA_DISTANCE}};

    private FreshWater() {
    }

    /** Whether the world was made with lake or river water in the column. */
    public static boolean isLakeOrRiver(World world, long x, long z) {
        TerrainGenerator terrain = world.terrain();
        if (terrain == null || world.getGeneratedWaterLevelAt(x, z) == WorldConfiguration.NO_WATER) {
            return false;
        }
        for (int[] probe : SEA_PROBES) {
            BiomeType biome = terrain.getBiomeAt((int) (x + probe[0]), (int) (z + probe[1]));
            if (biome == BiomeType.OCEAN || biome == BiomeType.ICE_FIELDS) {
                return false;
            }
        }
        return true;
    }

    /**
     * The middle of the water in the column, or null where bass do not live. The blocks are asked first:
     * most columns are dry, and asking the generator costs more.
     */
    public static Vector3d spotIn(World world, long x, long z) {
        if (!world.isColumnReadyAt(x, z)) {
            return null;
        }
        long bed = world.surfaceY(x, z); // water lets the sky through: over a lake this is its bed
        long top = bed;
        while (world.isWaterSourceAt(x, top, z)) {
            top++;
        }
        if (top - bed < MIN_DEPTH || areaAt(world, x, top - 1, z) < MIN_AREA || !isLakeOrRiver(world, x, z)) {
            return null;
        }
        return new Vector3d(x + 0.5, (bed + top) * 0.5, z + 0.5);
    }

    private static int areaAt(World world, long x, long y, long z) {
        int area = 0;
        for (int dx = -REACH; dx <= REACH; dx++) {
            for (int dz = -REACH; dz <= REACH; dz++) {
                if (world.isWaterSourceAt(x + dx, y, z + dz)) {
                    area++;
                }
            }
        }
        return area;
    }
}
