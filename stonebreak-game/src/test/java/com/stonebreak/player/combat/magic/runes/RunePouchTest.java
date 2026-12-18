package com.stonebreak.player.combat.magic.runes;

import org.junit.jupiter.api.Test;

import java.util.List;

import static com.stonebreak.player.combat.magic.runes.RuneOrigin.FRESH;
import static com.stonebreak.player.combat.magic.runes.RuneOrigin.STABILIZED;
import static com.stonebreak.player.combat.magic.runes.RuneType.*;
import static org.junit.jupiter.api.Assertions.*;

class RunePouchTest {

    private static RunePouch pouch(RuneCounts fresh, RuneCounts stable) {
        RunePouch p = new RunePouch();
        p.restore(RunePouchSnapshot.EMPTY.withFresh(fresh).withStable(stable));
        return p;
    }

    @Test
    void aNewSpellingFillsItselfFromThePouch() {
        RunePouch p = pouch(RuneCounts.of(FIRE, PROJECTILE, WATER), RuneCounts.EMPTY);
        p.redesign(0, SpellPattern.of(FIRE, PROJECTILE));
        assertTrue(p.slot(0).isArmed());
        assertEquals(RuneCounts.of(WATER), p.pool(FRESH), "only what the spelling needs is taken");
    }

    @Test
    void freshRunesFillBeforeStabilizedOnes() {
        RunePouch p = pouch(RuneCounts.of(FIRE), RuneCounts.of(FIRE, FIRE));
        p.redesign(0, SpellPattern.of(FIRE));
        assertEquals(FRESH, p.slot(0).fills().get(0), "fresh runes fade at rest, so they go first");
        p.consume(0);
        assertEquals(STABILIZED, p.slot(0).fills().get(0), "then the stabilized pool");
        assertEquals(1, p.pool(STABILIZED).get(FIRE));
    }

    @Test
    void aFreshRuneReturnedToThePouchReplacesAStabilizedOneInASlot() {
        RunePouch p = pouch(RuneCounts.of(FIRE), RuneCounts.of(FIRE));
        p.redesign(0, SpellPattern.of(FIRE)); // takes the fresh Fire
        p.redesign(1, SpellPattern.of(FIRE)); // only the stabilized Fire is left
        assertEquals(STABILIZED, p.slot(1).fills().get(0));

        p.redesign(0, null); // slot 0's fresh Fire goes back to the pouch
        assertEquals(FRESH, p.slot(1).fills().get(0), "the daily rune is spent first");
        assertEquals(RuneCounts.of(FIRE), p.pool(STABILIZED), "the permanent rune is back in its pool");
        assertTrue(p.pool(FRESH).isEmpty());
    }

    @Test
    void aShortSpellingTakesWhatThereIsAndWaitsForTheRest() {
        RunePouch p = pouch(RuneCounts.of(WATER), RuneCounts.EMPTY);
        p.redesign(1, SpellPattern.of(WATER, DURATION));
        assertEquals(1, p.slot(1).filledCount());
        assertFalse(p.slot(1).isArmed());

        p.restore(p.snapshot().withFresh(RuneCounts.of(DURATION)));
        assertTrue(p.slot(1).isArmed(), "new runes (a rest, a load) top the slot up");
    }

    @Test
    void slotsFillInOrder() {
        RunePouch p = pouch(RuneCounts.of(FIRE), RuneCounts.EMPTY);
        p.redesign(2, SpellPattern.of(FIRE));
        p.redesign(0, SpellPattern.of(FIRE));
        assertTrue(p.slot(2).isArmed(), "a slot keeps the runes it already holds");
        assertFalse(p.slot(0).isArmed());

        p.consume(2);
        p.restore(p.snapshot().withFresh(RuneCounts.of(FIRE)));
        assertTrue(p.slot(0).isArmed(), "the lowest slot is filled first");
        assertFalse(p.slot(2).isArmed());
    }

    @Test
    void castingSpendsTheRunesKeepsTheSpellingAndRefills() {
        RunePouch p = pouch(RuneCounts.of(WATER, WATER), RuneCounts.EMPTY);
        p.redesign(1, SpellPattern.of(WATER));
        p.consume(1);
        assertEquals(SpellPattern.of(WATER), p.slot(1).pattern());
        assertTrue(p.slot(1).isArmed(), "the second Water rune refilled it");
        assertTrue(p.pool(FRESH).isEmpty());
        p.consume(1);
        assertFalse(p.slot(1).isArmed(), "nothing left to refill with");
    }

    @Test
    void redesigningReturnsInscribedRunesToTheirPools() {
        RunePouch p = pouch(RuneCounts.of(FIRE), RuneCounts.of(PROJECTILE));
        p.redesign(0, SpellPattern.of(FIRE, PROJECTILE));
        assertTrue(p.slot(0).isArmed());

        p.redesign(0, null);
        assertFalse(p.slot(0).hasPattern());
        assertEquals(1, p.pool(FRESH).get(FIRE));
        assertEquals(1, p.pool(STABILIZED).get(PROJECTILE));
    }

    @Test
    void restIsOncePerDayAndANewPouchMayRestAtOnce() {
        RunePouch p = new RunePouch();
        assertTrue(p.canRest(0));
        p.restore(p.snapshot().withLastRestDay(4));
        assertFalse(p.canRest(4));
        assertTrue(p.canRest(5));
    }

    @Test
    void aRestoredPouchIsSanitized() {
        RunePouchSnapshot bloated = new RunePouchSnapshot(RuneCounts.EMPTY.plus(FIRE, 100_000), RuneCounts.EMPTY,
                List.of(SpellSlot.EMPTY), RunePouchSnapshot.NEVER_RESTED);
        RunePouch p = new RunePouch();
        p.restore(bloated);
        assertEquals(RunePouchSnapshot.MAX_COUNT, p.pool(FRESH).get(FIRE));
        assertEquals(com.stonebreak.player.PlayerConstants.RUNE_SPELL_SLOTS, p.slotCount());
    }

    @Test
    void theCantripIsAnyElementAndChoosingItMovesNoRunes() {
        RunePouch p = pouch(RuneCounts.of(FIRE), RuneCounts.EMPTY);
        assertEquals(FIRE, p.cantrip(), "a new pouch starts on Fire");
        RunePouchSnapshot before = p.snapshot();

        assertTrue(p.chooseCantrip(WATER));
        assertEquals(WATER, p.cantrip());
        assertEquals(before.withCantrip(WATER), p.snapshot(), "only the cantrip changed");

        assertFalse(p.chooseCantrip(POWER), "a modifier is no cantrip");
        assertFalse(p.chooseCantrip(null));
        assertEquals(WATER, p.cantrip());
        assertEquals(FIRE, before.withCantrip(RADIUS).cantrip(), "a stored modifier reads as the default");
    }

    @Test
    void theCantripSurvivesARest() {
        RunePouch p = new RunePouch();
        p.chooseCantrip(KINETIC);
        RestPlan plan = new RestPlan(null, null, RuneCounts.EMPTY.plus(FIRE, RestParams.BASE.batchSize()));
        RunePouchSnapshot rested = RestResolver.resolve(p.snapshot(), plan, RestParams.BASE, 1L,
                new java.util.SplittableRandom(1));
        assertEquals(KINETIC, rested.cantrip());
    }

    @Test
    void infiniteRunesArmEverySpellingAndSpendNothing() {
        RunePouch p = pouch(RuneCounts.of(FIRE), RuneCounts.of(WATER));
        p.redesign(0, SpellPattern.of(FIRE));
        p.redesign(1, SpellPattern.of(WIND, PROJECTILE)); // the pouch has neither
        RunePouchSnapshot owned = p.snapshot();

        p.setInfinite(true);
        assertTrue(p.slot(0).isArmed() && p.slot(1).isArmed());
        assertFalse(p.slot(2).isArmed(), "a slot with no spelling has nothing to cast");
        p.consume(0);
        p.consume(1);
        assertEquals(owned, p.snapshot(), "what is saved is what the player owns: none spent, none made up");

        p.setInfinite(false);
        assertTrue(p.slot(0).isArmed());
        assertFalse(p.slot(1).isArmed(), "back to the runes the player has");
    }
}
