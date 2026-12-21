package com.stonebreak.mobs.vulture.nest;

import com.openmason.engine.util.BlockPos;

import java.util.Objects;

/**
 * A vulture nest as it is saved with its middle block's cube ({@link NestSectionCodec}).
 *
 * @param centre    the middle one of its nine blocks
 * @param adult     whether its adult lives
 * @param chicks    how many of its chicks live
 * @param brood     how many chicks it has when whole
 * @param lastLoss  world tick its last bird died, or -1
 * @param destroyed its middle block was broken: no birds, ever again
 */
record NestRecord(BlockPos centre, boolean adult, int chicks, int brood, long lastLoss, boolean destroyed) {

    NestRecord {
        Objects.requireNonNull(centre, "centre");
        if (brood < NestTuning.MIN_BROOD || brood > NestTuning.MAX_BROOD || chicks < 0 || chicks > brood) {
            throw new IllegalArgumentException(chicks + " chicks of " + brood);
        }
    }

    /** A new nest, all its birds alive. */
    static NestRecord fresh(BlockPos centre, int brood) {
        return new NestRecord(centre, true, brood, brood, -1L, false);
    }
}
