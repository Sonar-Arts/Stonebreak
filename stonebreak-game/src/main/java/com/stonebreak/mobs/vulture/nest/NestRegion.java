package com.stonebreak.mobs.vulture.nest;

import java.util.Random;

/**
 * One 192x192 stretch of the world, home to one vulture nest at most. Its {@link #CANDIDATES} column
 * cubes are tried in an order of its own, fixed by the world seed.
 */
record NestRegion(int x, int z) {

    static final int CANDIDATES = NestTuning.SITE_COLUMNS * NestTuning.SITE_COLUMNS;
    /** Column cubes past this are beyond the int block coordinates a nest is kept in. */
    private static final long MAX_COLUMN = (Integer.MAX_VALUE >> 5) - NestTuning.REGION_COLUMNS;

    static NestRegion ofColumn(long cx, long cz) {
        return new NestRegion((int) Math.floorDiv(cx, (long) NestTuning.REGION_COLUMNS),
                (int) Math.floorDiv(cz, (long) NestTuning.REGION_COLUMNS));
    }

    /** Where column cube (cx, cz) comes in its region's order, from 0; -1 when no nest may stand in it. */
    static int rank(long seed, long cx, long cz) {
        int dx = Math.floorMod(cx, NestTuning.REGION_COLUMNS);
        int dz = Math.floorMod(cz, NestTuning.REGION_COLUMNS);
        if (dx >= NestTuning.SITE_COLUMNS || dz >= NestTuning.SITE_COLUMNS
                || Math.abs(cx) > MAX_COLUMN || Math.abs(cz) > MAX_COLUMN) {
            return -1;
        }
        return ofColumn(cx, cz).order(seed)[dx * NestTuning.SITE_COLUMNS + dz];
    }

    /** The ranks 0..24, dealt out to the region's candidate columns. */
    private int[] order(long seed) {
        Random random = new Random(seed ^ x * 0x9E3779B97F4A7C15L ^ z * 0xC2B2AE3D27D4EB4FL);
        int[] ranks = new int[CANDIDATES];
        for (int i = 0; i < CANDIDATES; i++) {
            int j = random.nextInt(i + 1);
            ranks[i] = ranks[j];
            ranks[j] = i;
        }
        return ranks;
    }
}
