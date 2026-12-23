package com.stonebreak.mobs.vulture.nest;

import com.stonebreak.world.TimeOfDay;

/** Every number of where a vulture nest stands and when its birds come back. */
final class NestTuning {

    /** Column cubes across one region: 6 x 32 = 192 blocks, with at most one nest. */
    static final int REGION_COLUMNS = 6;
    /** Column cubes across a region a nest may stand in; the last stays empty, so two nests are over 32 blocks apart. */
    static final int SITE_COLUMNS = 5;

    /** Most blocks between the highest and lowest ground under a nest; the low cells are filled up. */
    static final int MAX_SPREAD = 2;
    /** A nest looks down on what lies this far off... */
    static final int OUTLOOK = 14;
    /** ...in at least this many of the eight directions... */
    static final int OUTLOOK_LOWER = 5;
    /** ...by at least this many blocks. */
    static final int OUTLOOK_DROP = 2;
    /** The highest flat spots looked at in one column, and how many good ones are put to the biome test. */
    static final int MAX_LOOKED_AT = 96;
    static final int MAX_SPOTS = 24;

    /** Column cubes the survey turns over in one tick, at most one of them searched. */
    static final int COLUMNS_PER_TICK = 4;
    /** Seconds the survey rests after the terrain (or the disk) failed it. */
    static final float RETRY_SECONDS = 10.0f;

    static final int MIN_BROOD = 2;
    static final int MAX_BROOD = 3;
    /** World ticks from the last bird lost until the nest is whole again: three days. */
    static final long RESPAWN_TICKS = 3L * TimeOfDay.TICKS_PER_DAY;
    /** No bird comes back while a player is this near. */
    static final float WATCHED_RADIUS = 24.0f;
    /** Height of the nest block's floor, on which the birds stand; its rim is 0.25 thick (SB_Vulture_Nest). */
    static final double FLOOR = 0.5;
    /** How far from the middle, on each axis, a chick sits: clear of the adult, inside the rim. */
    static final double CHICK_SEAT = 0.875;

    private NestTuning() {
    }
}
