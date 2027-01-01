package com.stonebreak.ui.runes;

import com.stonebreak.player.combat.ManaController;
import com.stonebreak.player.combat.magic.runes.RestParams;
import com.stonebreak.player.combat.magic.runes.RuneCounts;
import com.stonebreak.player.combat.magic.runes.RuneOrigin;
import com.stonebreak.player.combat.magic.runes.RunePouch;
import com.stonebreak.player.combat.magic.runes.RunePouchSnapshot;
import com.stonebreak.player.combat.magic.runes.SpellPattern;
import com.stonebreak.ui.runes.RuneScreenController.Column;
import com.stonebreak.ui.runes.RuneScreenController.Source;
import com.stonebreak.ui.runes.RuneScreenController.Tab;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static com.stonebreak.player.PlayerConstants.RUNE_PATTERN_EDIT_MANA_COST;
import static com.stonebreak.player.combat.magic.runes.RuneType.*;
import static org.junit.jupiter.api.Assertions.*;

class RuneScreenControllerTest {

    private final RunePouch pouch = new RunePouch();
    private final ManaController mana = new ManaController(50f, 0f);
    private final AtomicLong today = new AtomicLong(3);
    private final AtomicBoolean nearCraft = new AtomicBoolean(true);
    private final RuneScreenController c = new RuneScreenController(new RuneScreenController.Context(
            pouch, mana, () -> new RestParams(4, 2, 10), today::get, nearCraft::get, () -> new java.util.Random(1)));

    private void stock(RuneCounts fresh, RuneCounts stable) {
        pouch.restore(RunePouchSnapshot.EMPTY.withFresh(fresh).withStable(stable).withLastRestDay(2));
    }

    @Test
    void writingASpellingCostsManaOnlyWhenItChangesAndOnlyAtACraftingSpot() {
        c.open(Source.POUCH);
        assertNull(c.beginEdit(0));
        c.draftAdd(FIRE);
        c.draftAdd(PROJECTILE);
        assertNull(c.draftProblem());
        assertEquals("Spelling saved.", c.saveDraft());
        assertEquals(SpellPattern.of(FIRE, PROJECTILE), pouch.slot(0).pattern());
        assertEquals(50f - RUNE_PATTERN_EDIT_MANA_COST, mana.getMana(), 1e-5);

        c.beginEdit(0);
        assertNull(c.saveDraft(), "saving it unchanged is free");
        assertEquals(50f - RUNE_PATTERN_EDIT_MANA_COST, mana.getMana(), 1e-5);

        nearCraft.set(false);
        assertNotNull(c.beginEdit(1), "away from a workbench or campfire");
        assertEquals(-1, c.editSlot());
    }

    @Test
    void theDraftSaysWhatItDoes() {
        c.open(Source.POUCH);
        c.beginEdit(0);
        for (var rune : new com.stonebreak.player.combat.magic.runes.RuneType[]{
                FIRE, PROJECTILE, ELECTRICITY, DURATION, RADIUS}) {
            assertNull(c.draftAdd(rune));
        }
        assertEquals("Fire bolt, then electricity area (held, steered).", c.message());
        c.draftRemoveLast();
        c.draftRemoveLast();
        assertEquals("Fire bolt, then electricity burst.", c.message());
    }

    private String described(com.stonebreak.player.combat.magic.runes.RuneType... runes) {
        c.open(Source.POUCH);
        c.beginEdit(0);
        c.draftClear();
        for (var rune : runes) assertNull(c.draftAdd(rune));
        return c.message();
    }

    @Test
    void theDraftWarnsWhenItsFireBurnsAwayItsOwnRot() {
        String note = "Fire burns away this spell's rot.";
        assertTrue(described(BLIGHT, FIRE).endsWith(". " + note), c.message());
        assertFalse(described(FIRE, BLIGHT).contains(note), "only Blight before Fire");
        assertFalse(described(BLIGHT, PROJECTILE, FIRE, RADIUS).contains(note), "two steps, not one fused hit");
    }

    @Test
    void powerReadsAsWhatKineticDoesWithIt() {
        assertTrue(described(KINETIC, PROJECTILE, POWER).contains("pierces and pushes along"), c.message());
        assertTrue(described(KINETIC, RADIUS, POWER).contains("pulls in"), c.message());
        assertTrue(described(FIRE, RADIUS, POWER).contains("throws back"), c.message());
    }

    @Test
    void anInvalidDraftIsNotSaved() {
        c.open(Source.POUCH);
        c.beginEdit(0);
        c.draftAdd(PROJECTILE);
        assertNotNull(c.draftProblem());
        assertNotNull(c.saveDraft());
        assertFalse(pouch.slot(0).hasPattern());
        assertEquals(50f, mana.getMana(), 1e-5);
    }

    @Test
    void aSavedSpellingIsReadyAtOnceWhenThePouchHoldsItsRunes() {
        stock(RuneCounts.of(WATER, DURATION), RuneCounts.EMPTY);
        c.open(Source.POUCH);
        c.beginEdit(1);
        c.draftAdd(WATER);
        c.draftAdd(DURATION);
        assertEquals("Spelling saved.", c.saveDraft());
        assertTrue(pouch.slot(1).isArmed(), "no dragging: the slot filled itself");
        assertTrue(pouch.pool(RuneOrigin.FRESH).isEmpty());
    }

    @Test
    void theRestTabNeedsACampfireOrASleptThroughNight() {
        stock(RuneCounts.of(FIRE), RuneCounts.EMPTY);
        c.open(Source.POUCH);
        assertFalse(c.canRest());
        assertEquals(Tab.POUCH, c.tab());
        assertNotNull(c.showTab(Tab.REST));

        c.open(Source.BED);
        assertTrue(c.canRest());
        assertEquals(Tab.REST, c.tab(), "waking from a night's sleep opens on the rest");

        c.open(Source.CAMPFIRE);
        assertTrue(c.canRest());
    }

    @Test
    void restingFollowsThePlanAndOnlyOncePerDay() {
        stock(RuneCounts.EMPTY.plus(FIRE, 3), RuneCounts.EMPTY);
        c.open(Source.CAMPFIRE);
        c.step(Column.KEEP, FIRE, 1);
        c.step(Column.KEEP, FIRE, 1);
        assertNotNull(c.step(Column.KEEP, FIRE, 1), "the rate is 2");
        assertEquals(2, c.keep().get(FIRE));

        assertNotNull(c.restProblem(), "tomorrow's batch is not chosen yet");
        for (int i = 0; i < 4; i++) c.step(Column.BATCH, WATER, 1);
        assertNotNull(c.step(Column.BATCH, WATER, 1), "the batch is 4");
        assertNull(c.restProblem());

        assertNotNull(c.rest());
        assertEquals(2, pouch.pool(RuneOrigin.STABILIZED).get(FIRE));
        assertEquals(RuneCounts.EMPTY.plus(WATER, 4), pouch.pool(RuneOrigin.FRESH));
        assertEquals(Tab.POUCH, c.tab());
        assertFalse(c.canRest(), "once per day");

        today.set(4);
        assertTrue(c.canRest());
    }

    @Test
    void swapsOpenOnlyAtAFullPoolAndMustBePaired() {
        stock(RuneCounts.EMPTY.plus(WATER, 2), RuneCounts.EMPTY.plus(FIRE, 10));
        c.open(Source.CAMPFIRE);
        assertNull(c.step(Column.SWAP_IN, WATER, 1));
        assertNotNull(c.restProblem());
        for (int i = 0; i < 4; i++) c.step(Column.BATCH, POWER, 1);
        assertEquals("Pair every rune swapped in with one swapped out.", c.restProblem());
        assertNull(c.step(Column.SWAP_OUT, FIRE, 1));
        assertNull(c.restProblem());
        c.rest();
        assertEquals(9, pouch.pool(RuneOrigin.STABILIZED).get(FIRE));
        assertEquals(1, pouch.pool(RuneOrigin.STABILIZED).get(WATER));
    }

    @Test
    void theCantripIsChosenAnywhereForFree() {
        nearCraft.set(false);
        c.open(Source.POUCH);
        float before = mana.getMana();
        assertEquals("Cantrip: Splash (Water)", c.chooseCantrip(WATER));
        assertEquals(WATER, pouch.cantrip());
        assertEquals(before, mana.getMana(), "choosing costs nothing");
        assertEquals("Cantrips need an element.", c.chooseCantrip(DURATION));
        assertEquals(WATER, pouch.cantrip());
    }

    @Test
    void theCantripDropDownOpensAndAPickClosesIt() {
        c.open(Source.POUCH);
        assertFalse(c.isCantripListOpen(), "the screen opens with the list shut");
        c.toggleCantripList();
        assertTrue(c.isCantripListOpen());
        c.toggleCantripList();
        assertFalse(c.isCantripListOpen(), "a second click on the cantrip shuts it");

        c.toggleCantripList();
        c.chooseCantrip(WIND);
        assertEquals(WIND, pouch.cantrip(), "the pick replaces the cantrip");
        assertFalse(c.isCantripListOpen(), "and closes the list");

        c.toggleCantripList();
        c.chooseCantrip(POWER);
        assertTrue(c.isCantripListOpen(), "a refused pick leaves it open");
        c.showTab(Tab.POUCH);
        assertFalse(c.isCantripListOpen(), "changing tab shuts it");
        c.toggleCantripList();
        c.close();
        c.open(Source.POUCH);
        assertFalse(c.isCantripListOpen(), "reopening the screen starts shut");
    }
}
