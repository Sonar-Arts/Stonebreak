package com.stonebreak.player.combat.magic.runes;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.SplittableRandom;

import static com.stonebreak.player.combat.magic.runes.RuneOrigin.FRESH;
import static com.stonebreak.player.combat.magic.runes.RuneType.*;
import static org.junit.jupiter.api.Assertions.*;

/** Every branch of the Rules of Runes rest, at batch 10 / rate 2 / capacity 10. */
class RestResolverTest {

    private static final RestParams P = new RestParams(10, 2, 10);
    private static final RuneCounts BATCH = RuneCounts.EMPTY.plus(FIRE, 5).plus(PROJECTILE, 5);

    private static RunePouchSnapshot pouch(RuneCounts fresh, RuneCounts stable) {
        return RunePouchSnapshot.EMPTY.withFresh(fresh).withStable(stable);
    }

    private static RunePouchSnapshot rest(RunePouchSnapshot pouch, RestPlan plan) {
        return RestResolver.resolve(pouch, plan, P, 7, new SplittableRandom(1));
    }

    @Test
    void designatedRunesStabilizeUpToTheRateAndTheRestFade() {
        RunePouchSnapshot before = pouch(RuneCounts.EMPTY.plus(WATER, 4).plus(RADIUS, 2), RuneCounts.EMPTY);
        RunePouchSnapshot after = rest(before, new RestPlan(RuneCounts.EMPTY.plus(WATER, 3), List.of(), BATCH));

        assertEquals(2, after.stable().get(WATER), "the rate caps stabilizations");
        assertEquals(2, after.stable().total());
        assertEquals(BATCH, after.fresh(), "the old fresh runes fade; the batch replaces them");
        assertEquals(7, after.lastRestDay());
    }

    @Test
    void capacityCapsStabilizations() {
        RunePouchSnapshot before = pouch(RuneCounts.EMPTY.plus(WATER, 4), RuneCounts.EMPTY.plus(FIRE, 9));
        RunePouchSnapshot after = rest(before, new RestPlan(RuneCounts.EMPTY.plus(WATER, 2), List.of(), BATCH));
        assertEquals(10, after.stable().total());
        assertEquals(1, after.stable().get(WATER));
    }

    @Test
    void swapsRunOnlyAtAFullPoolAndEachDestroysTheDisplacedRune() {
        RunePouchSnapshot full = pouch(RuneCounts.EMPTY.plus(WATER, 3), RuneCounts.EMPTY.plus(FIRE, 10));
        RestPlan swap = new RestPlan(RuneCounts.EMPTY,
                List.of(new RestPlan.Swap(WATER, FIRE), new RestPlan.Swap(WATER, FIRE), new RestPlan.Swap(WATER, FIRE)),
                BATCH);
        RunePouchSnapshot after = rest(full, swap);
        assertEquals(2, after.stable().get(WATER), "swaps share the rate budget");
        assertEquals(8, after.stable().get(FIRE));
        assertEquals(10, after.stable().total());

        RunePouchSnapshot roomy = pouch(RuneCounts.EMPTY.plus(WATER, 3), RuneCounts.EMPTY.plus(FIRE, 5));
        RunePouchSnapshot notFull = rest(roomy, new RestPlan(RuneCounts.EMPTY,
                List.of(new RestPlan.Swap(WATER, FIRE)), BATCH));
        assertEquals(5, notFull.stable().get(FIRE), "no swap while capacity is free");
        assertEquals(0, notFull.stable().get(WATER));
    }

    @Test
    void designatingNothingFillsFreeCapacityAtRandomWithoutWaste() {
        RunePouchSnapshot before = pouch(RuneCounts.EMPTY.plus(WATER, 3).plus(POWER, 3), RuneCounts.EMPTY);
        RunePouchSnapshot after = rest(before, new RestPlan(RuneCounts.EMPTY, List.of(), BATCH));
        assertEquals(2, after.stable().total(), "random picks up to the rate");
        assertTrue(RuneCounts.EMPTY.plus(WATER, 3).plus(POWER, 3).contains(after.stable()));
    }

    @Test
    void inscribedRunesComeBackAtRestAndSlotsKeepTheirSpellings() {
        RunePouch live = new RunePouch();
        live.restore(pouch(RuneCounts.of(FIRE), RuneCounts.of(PROJECTILE)));
        live.redesign(0, SpellPattern.of(FIRE, PROJECTILE));
        live.inscribe(0, FIRE, FRESH, InscriptionGate.DROP);
        live.inscribe(0, PROJECTILE, RuneOrigin.STABILIZED, InscriptionGate.DROP);

        RestLimits limits = RestResolver.preview(live.snapshot(), P);
        assertEquals(1, limits.candidates().get(FIRE), "an inscribed fresh rune is a candidate");
        assertEquals(1, limits.stable().get(PROJECTILE), "an inscribed stable rune still counts as stored");

        RunePouchSnapshot after = rest(live.snapshot(), new RestPlan(RuneCounts.of(FIRE), List.of(), BATCH));
        assertEquals(1, after.stable().get(FIRE));
        assertEquals(1, after.stable().get(PROJECTILE));
        assertEquals(SpellPattern.of(FIRE, PROJECTILE), after.slot(0).pattern());
        assertEquals(0, after.slot(0).filledCount());
    }

    @Test
    void theBatchMustBeExactlyTheBatchSize() {
        RestPlan shortBatch = new RestPlan(RuneCounts.EMPTY, List.of(), RuneCounts.of(FIRE));
        assertNotNull(RestResolver.validate(shortBatch, P));
        assertThrows(IllegalArgumentException.class, () -> rest(RunePouchSnapshot.EMPTY, shortBatch));
    }

    @Test
    void previewIsPure() {
        RunePouchSnapshot before = pouch(RuneCounts.of(FIRE, WATER), RuneCounts.of(POWER));
        RestLimits l = RestResolver.preview(before, P);
        assertEquals(2, l.maxStabilize());
        assertEquals(9, l.free());
        assertEquals(0, l.swapBudget(2), "swaps need a full pool");
        assertEquals(pouch(RuneCounts.of(FIRE, WATER), RuneCounts.of(POWER)), before);
    }
}
