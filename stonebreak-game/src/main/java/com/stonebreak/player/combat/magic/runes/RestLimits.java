package com.stonebreak.player.combat.magic.runes;

/**
 * What a rest can do, before the player designates anything: the caps the rest screen applies,
 * so over-designation cannot happen (Rules of Runes, flaw 4).
 *
 * @param candidates every fresh rune at rest: uninscribed leftovers and unconsumed inscribed ones
 * @param stable     the permanent pool, inscribed stable runes returned to it
 * @param free       stabilized capacity still free
 * @param params     the levers this rest runs on
 */
public record RestLimits(RuneCounts candidates, RuneCounts stable, int free, RestParams params) {

    /** The most runes that can be stabilized on this rest. */
    public int maxStabilize() {
        return Math.min(Math.min(params.rate(), free), candidates.total());
    }

    /**
     * Swaps still allowed after {@code stabilized} picks: only once those picks fill the pool,
     * and only out of what is left of the rate.
     */
    public int swapBudget(int stabilized) {
        return stabilized >= free ? Math.max(0, params.rate() - stabilized) : 0;
    }
}
