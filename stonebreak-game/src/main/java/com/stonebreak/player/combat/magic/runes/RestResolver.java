package com.stonebreak.player.combat.magic.runes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.random.RandomGenerator;

/**
 * Rest, as the Rules of Runes settle it, as a pure function of the pouch. {@link #preview} never
 * changes anything; {@link #resolve} returns the pouch after rest, which the caller commits.
 * The order:
 * <ol>
 *   <li>Slots clear: unconsumed inscribed runes return (fresh ones as candidates, stable ones
 *       to the permanent pool); spellings stay.</li>
 *   <li>Designated stabilizations convert, up to the smaller of the rate and free capacity.</li>
 *   <li>At a full pool, designated swaps run out of what is left of the rate; each destroys the
 *       stored rune it displaces.</li>
 *   <li>If nothing was designated and capacity is free, random candidates fill it (no waste).</li>
 *   <li>Every other candidate fades, and the player's chosen batch becomes the fresh pool.</li>
 * </ol>
 */
public final class RestResolver {

    private RestResolver() {
    }

    /** The caps for a rest of {@code pouch}. Pure. */
    public static RestLimits preview(RunePouchSnapshot pouch, RestParams params) {
        RuneCounts candidates = pouch.fresh();
        RuneCounts stable = pouch.stable();
        for (SpellSlot s : pouch.slots()) {
            candidates = candidates.plus(s.inscribed(RuneOrigin.FRESH));
            stable = stable.plus(s.inscribed(RuneOrigin.STABILIZED));
        }
        int free = Math.max(0, params.capacity() - stable.total());
        return new RestLimits(candidates, stable, free, params);
    }

    /** Why {@code plan} cannot be rested on, or null when it can. */
    public static String validate(RestPlan plan, RestParams params) {
        int batch = plan.batch().total();
        if (batch != params.batchSize()) {
            return "Choose " + params.batchSize() + " runes for tomorrow (" + batch + " chosen).";
        }
        return null;
    }

    /**
     * The pouch after resting on {@code plan}.
     *
     * @throws IllegalArgumentException when {@link #validate} rejects the plan
     */
    public static RunePouchSnapshot resolve(RunePouchSnapshot pouch, RestPlan plan, RestParams params,
                                            long today, RandomGenerator rng) {
        String error = validate(plan, params);
        if (error != null) throw new IllegalArgumentException(error);

        RestLimits limits = preview(pouch, params);
        RuneCounts candidates = limits.candidates();
        RuneCounts stable = limits.stable();
        int budget = params.rate();
        int free = limits.free();

        RuneCounts picks = take(plan.stabilize(), candidates, Math.min(budget, free));
        candidates = candidates.minus(picks);
        stable = stable.plus(picks);
        budget -= picks.total();
        free -= picks.total();

        if (free == 0) {
            for (RestPlan.Swap swap : plan.swaps()) {
                if (budget <= 0) break;
                if (swap.incoming() == swap.displaced()
                        || candidates.get(swap.incoming()) <= 0 || stable.get(swap.displaced()) <= 0) {
                    continue;
                }
                stable = stable.minus(swap.displaced(), 1).plus(swap.incoming(), 1);
                candidates = candidates.minus(swap.incoming(), 1);
                budget--;
            }
        }

        if (plan.designatesNothing() && free > 0) {
            stable = stable.plus(randomPick(candidates, Math.min(budget, free), rng));
        }

        List<SpellSlot> cleared = new ArrayList<>(pouch.slots().size());
        for (SpellSlot s : pouch.slots()) cleared.add(s.consumed());
        return new RunePouchSnapshot(plan.batch(), stable, cleared, today, pouch.cantrip());
    }

    /** Up to {@code limit} of {@code wanted}, never more of a type than {@code available}; in type order. */
    private static RuneCounts take(RuneCounts wanted, RuneCounts available, int limit) {
        RuneCounts out = RuneCounts.EMPTY;
        int left = limit;
        for (RuneType t : RuneType.values()) {
            if (left <= 0) break;
            int n = Math.min(Math.min(wanted.get(t), available.get(t)), left);
            if (n > 0) {
                out = out.plus(t, n);
                left -= n;
            }
        }
        return out;
    }

    /** {@code n} runes drawn uniformly from the individual runes in {@code from}. */
    private static RuneCounts randomPick(RuneCounts from, int n, RandomGenerator rng) {
        List<RuneType> all = from.expand();
        int count = Math.min(n, all.size());
        for (int i = 0; i < count; i++) {
            Collections.swap(all, i, i + rng.nextInt(all.size() - i));
        }
        return RuneCounts.of(all.subList(0, count).toArray(RuneType[]::new));
    }
}
