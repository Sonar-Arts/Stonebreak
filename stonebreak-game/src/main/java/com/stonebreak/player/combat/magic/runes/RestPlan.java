package com.stonebreak.player.combat.magic.runes;

import java.util.List;

/**
 * What the player designated on the rest screen.
 *
 * @param stabilize candidates to convert into the permanent pool
 * @param swaps     at a full pool: candidates to swap in, each destroying a stored rune
 * @param batch     the types of the next daily batch, totalling the batch size
 */
public record RestPlan(RuneCounts stabilize, List<Swap> swaps, RuneCounts batch) {

    /** One swap: {@code incoming} takes the place of {@code displaced}, which is destroyed. */
    public record Swap(RuneType incoming, RuneType displaced) { }

    public RestPlan {
        stabilize = stabilize == null ? RuneCounts.EMPTY : stabilize;
        swaps = swaps == null ? List.of() : List.copyOf(swaps);
        batch = batch == null ? RuneCounts.EMPTY : batch;
    }

    /** True when the player chose nothing to keep, which lets the no-waste fallback run. */
    public boolean designatesNothing() {
        return stabilize.isEmpty() && swaps.isEmpty();
    }
}
