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
    void inscribingMovesARuneFromItsPoolIntoTheSlot() {
        RunePouch p = pouch(RuneCounts.of(FIRE, PROJECTILE), RuneCounts.EMPTY);
        p.redesign(0, SpellPattern.of(FIRE, PROJECTILE));

        assertEquals(RunePouch.Inscribe.OK, p.inscribe(0, FIRE, FRESH, InscriptionGate.DROP));
        assertEquals(0, p.pool(FRESH).get(FIRE));
        assertFalse(p.slot(0).isArmed());
        assertEquals(RunePouch.Inscribe.OK, p.inscribe(0, PROJECTILE, FRESH, InscriptionGate.DROP));
        assertTrue(p.slot(0).isArmed());
    }

    @Test
    void inscribingRefusesWhatTheSlotCannotTake() {
        RunePouch p = pouch(RuneCounts.of(FIRE, FIRE, WATER), RuneCounts.EMPTY);
        assertEquals(RunePouch.Inscribe.NO_SPELLING, p.inscribe(0, FIRE, FRESH, InscriptionGate.DROP));
        p.redesign(0, SpellPattern.of(FIRE));
        assertEquals(RunePouch.Inscribe.NOT_NEEDED, p.inscribe(0, WATER, FRESH, InscriptionGate.DROP));
        assertEquals(RunePouch.Inscribe.NO_RUNE, p.inscribe(0, FIRE, STABILIZED, InscriptionGate.DROP));
        assertEquals(RunePouch.Inscribe.REFUSED, p.inscribe(0, FIRE, FRESH, (t, s) -> false));
        assertEquals(RunePouch.Inscribe.OK, p.inscribe(0, FIRE, FRESH, InscriptionGate.DROP));
        assertEquals(RunePouch.Inscribe.NOT_NEEDED, p.inscribe(0, FIRE, FRESH, InscriptionGate.DROP), "already full");
        assertEquals(1, p.pool(FRESH).get(FIRE), "refusals cost nothing");
    }

    @Test
    void castingSpendsTheRunesButKeepsTheSpelling() {
        RunePouch p = pouch(RuneCounts.of(WATER), RuneCounts.EMPTY);
        p.redesign(1, SpellPattern.of(WATER));
        p.inscribe(1, WATER, FRESH, InscriptionGate.DROP);
        p.consume(1);
        assertEquals(SpellPattern.of(WATER), p.slot(1).pattern());
        assertFalse(p.slot(1).isArmed());
        assertTrue(p.pool(FRESH).isEmpty());
    }

    @Test
    void redesigningReturnsInscribedRunesToTheirPools() {
        RunePouch p = pouch(RuneCounts.of(FIRE), RuneCounts.of(PROJECTILE));
        p.redesign(0, SpellPattern.of(FIRE, PROJECTILE));
        p.inscribe(0, FIRE, FRESH, InscriptionGate.DROP);
        p.inscribe(0, PROJECTILE, STABILIZED, InscriptionGate.DROP);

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
}
