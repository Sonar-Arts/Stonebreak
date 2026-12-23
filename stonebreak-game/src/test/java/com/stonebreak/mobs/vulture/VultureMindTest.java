package com.stonebreak.mobs.vulture;

import com.stonebreak.mobs.vulture.VultureMind.State;
import com.stonebreak.world.TimeOfDay;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** When a vulture changes its mind, and how long it holds a grudge. No world, no flight. */
class VultureMindTest {

    private static final float DT = 0.05f;

    private final VultureMind mind = new VultureMind();
    private final Prey sheep = new FakePrey();

    /** Lets {@code seconds} of hunting time pass over a standing nest. */
    private void pass(float seconds) {
        pass(seconds, true, true);
    }

    private void pass(float seconds, boolean huntingHour, boolean nestStands) {
        for (float t = 0f; t < seconds; t += DT) {
            mind.tick(DT, huntingHour, nestStands);
        }
    }

    private void watch(float seconds, boolean exposed) {
        for (float t = 0f; t < seconds && mind.state() == State.STALK; t += DT) {
            mind.watch(DT, exposed);
        }
    }

    private void stalk() {
        pass(DT);
        assertEquals(State.SCOUT, mind.state());
        mind.hunt(sheep);
        assertEquals(State.STALK, mind.state());
        assertSame(sheep, mind.prey());
    }

    private void carry() {
        stalk();
        mind.dive();
        assertEquals(State.SWOOP, mind.state());
        assertSame(sheep, mind.prey());
        mind.grabbed();
        assertEquals(State.CARRY, mind.state());
        assertSame(sheep, mind.prey());
    }

    @Test
    void itHuntsFromNoonUntilSunset() {
        assertFalse(VultureTuning.isHuntingHour(0));
        assertFalse(VultureTuning.isHuntingHour(TimeOfDay.NOON - 1));
        assertTrue(VultureTuning.isHuntingHour(TimeOfDay.NOON));
        assertTrue(VultureTuning.isHuntingHour(TimeOfDay.SUNSET - 1));
        assertFalse(VultureTuning.isHuntingHour(TimeOfDay.SUNSET));
    }

    @Test
    void itRoostsOutsideTheHuntingHours() {
        pass(5f, false, true);
        assertEquals(State.ROOST, mind.state());
        stalk();
        pass(DT, false, true);
        assertEquals(State.ROOST, mind.state(), "a stalk is dropped at sunset");
        assertNull(mind.prey());
    }

    @Test
    void preyOutOfSightLongEnoughGotAwayAndIsLeftAloneForAWhile() {
        stalk();
        watch(VultureTuning.LOSE_SECONDS - 1f, false);
        assertEquals(State.STALK, mind.state());
        watch(1.2f, false);
        assertEquals(State.SCOUT, mind.state());
        assertTrue(mind.ignores(sheep));

        pass(VultureTuning.IGNORE_SECONDS - 1f);
        assertTrue(mind.ignores(sheep));
        pass(1.2f);
        assertFalse(mind.ignores(sheep));
    }

    @Test
    void aGlimpseOfThePreyStartsTheCountAgain() {
        stalk();
        watch(VultureTuning.LOSE_SECONDS - 1f, false);
        mind.watch(DT, true);
        watch(VultureTuning.LOSE_SECONDS - 1f, false);
        assertEquals(State.STALK, mind.state());
    }

    @Test
    void aDiveThatFailsIsRecoveredFromBeforeTheNextHunt() {
        stalk();
        mind.dive();
        mind.breakOff();
        assertEquals(State.RECOVER, mind.state());
        assertFalse(mind.ignores(sheep), "it comes back for the same prey");
        pass(VultureTuning.RECOVER_SECONDS - 1f);
        assertEquals(State.RECOVER, mind.state());
        pass(1.2f);
        assertEquals(State.SCOUT, mind.state());
    }

    @Test
    void preyBroughtHomeKeepsItContentForLonger() {
        carry();
        mind.delivered();
        assertTrue(mind.ignores(sheep));
        pass(VultureTuning.FED_SECONDS - 1f);
        assertEquals(State.RECOVER, mind.state());
        pass(1.2f);
        assertEquals(State.SCOUT, mind.state());
    }

    @Test
    void aCarryIsFinishedAfterSunsetAndThenItRoosts() {
        carry();
        pass(20f, false, true);
        assertEquals(State.CARRY, mind.state());
        mind.delivered();
        pass(VultureTuning.FED_SECONDS + 0.2f, false, true);
        assertEquals(State.ROOST, mind.state());
    }

    @Test
    void aHitDrivesItOffUnlessItsTalonsAreFull() {
        mind.hurt();
        assertEquals(State.RECOVER, mind.state(), "even off its nest");
        pass(VultureTuning.RECOVER_SECONDS + 0.2f);
        stalk();
        mind.hurt();
        assertEquals(State.RECOVER, mind.state());

        pass(VultureTuning.RECOVER_SECONDS + 0.2f);
        carry();
        mind.hurt();
        assertEquals(State.CARRY, mind.state());
    }

    @Test
    void aHitWhileRecoveringNeverShortensTheRest() {
        carry();
        mind.delivered();
        mind.hurt();
        pass(VultureTuning.RECOVER_SECONDS + 1f);
        assertEquals(State.RECOVER, mind.state());
    }

    @Test
    void itLeavesOnceItsNestIsGoneButLetsGoOfItsPreyFirst() {
        carry();
        pass(1f, true, false);
        assertEquals(State.CARRY, mind.state(), "it sets the prey down first");
        mind.delivered();
        pass(DT, true, false);
        assertEquals(State.LEAVE, mind.state());
        mind.hurt();
        assertEquals(State.LEAVE, mind.state(), "nothing turns it back");
    }

    // ─── Guarding ────────────────────────────────────────────────────────────

    private final Prey player = new FakePrey();

    @Test
    void aWarningIgnoredForItsWholeLengthTurnsIntoAnAttack() {
        pass(DT, false, true);
        mind.warn(player);
        assertEquals(State.WARN, mind.state());
        assertFalse(mind.guarding(), "a warning is not yet a fight");
        pass(VultureTuning.WARN_SECONDS - 0.2f, false, true);
        assertEquals(State.WARN, mind.state());
        pass(0.4f, false, true);
        assertEquals(State.STALK, mind.state());
        assertSame(player, mind.intruder());
    }

    @Test
    void backingOffCalmsIt() {
        mind.warn(player);
        mind.calm();
        assertEquals(State.ROOST, mind.state());
        assertNull(mind.intruder());
    }

    @Test
    void aHitWhileItWarnsIsAnswered() {
        mind.warn(player);
        mind.hurt();
        assertEquals(State.STALK, mind.state());
        assertSame(player, mind.intruder());
    }

    @Test
    void itGuardsThroughTheHuntingHoursUntilTheIntruderIsGone() {
        mind.defend(player);
        pass(1f, true, true);
        assertEquals(State.STALK, mind.state());
        pass(1f, false, true);
        assertEquals(State.STALK, mind.state(), "a defence is not dropped at sunset");
        mind.breakOff();
        assertEquals(State.RECOVER, mind.state());
        pass(VultureTuning.DEFEND_RECOVER_SECONDS + 0.1f, true, true);
        assertEquals(State.ROOST, mind.state(), "back to the nest to look for them, even at noon");
        assertSame(player, mind.intruder());
    }

    @Test
    void anIntruderLostForAMomentIsStillTheOneItWants() {
        mind.defend(player);
        mind.lostPrey();
        assertEquals(State.ROOST, mind.state());
        assertSame(player, mind.intruder());
        mind.defend(player);
        mind.giveUp(); // hid for good
        assertEquals(State.ROOST, mind.state());
        assertNull(mind.intruder());
        assertFalse(mind.ignores(player), "hiding is no reason to be left alone in a hunt");
    }

    @Test
    void anIntruderThrownOffEndsTheFight() {
        mind.defend(player);
        mind.dive();
        mind.grabbed();
        assertEquals(State.CARRY, mind.state());
        assertTrue(mind.guarding());
        mind.delivered();
        assertEquals(State.RECOVER, mind.state());
        assertNull(mind.intruder());
    }

    // ─── Avenging a chick ────────────────────────────────────────────────────

    private void throwOff() {
        mind.dive();
        mind.grabbed();
        mind.delivered();
    }

    @Test
    void whoeverHurtsAChickIsWhatItGoesForWhateverItWasDoing() {
        stalk();
        assertTrue(mind.avenge(player));
        assertEquals(State.STALK, mind.state());
        assertSame(player, mind.prey());
        assertTrue(mind.avenging());
        assertFalse(mind.avenge(player), "a second blow does not start the chase again");
    }

    @Test
    void nothingButThrowingThemOffEndsIt() {
        stalk();
        mind.avenge(player);
        watch(VultureTuning.STALK_MAX_SECONDS + VultureTuning.LOSE_SECONDS, false); // hidden all the while
        pass(1f, false, true); // sunset
        mind.hurt();
        pass(1f, false, false); // even its nest broken
        assertEquals(State.STALK, mind.state());
        assertSame(player, mind.prey());

        mind.dive();
        mind.breakOff(); // dodged
        pass(VultureTuning.DEFEND_RECOVER_SECONDS + 0.1f);
        assertEquals(State.STALK, mind.state(), "at them again");
        throwOff();
        assertFalse(mind.avenging());
        assertNull(mind.intruder());
        assertTrue(mind.ignores(player), "settled: it does not hunt them straight after");
    }

    @Test
    void eachWhoHurtAChickHasTheirTurn() {
        Prey other = new FakePrey();
        pass(DT);
        mind.avenge(player);
        assertFalse(mind.avenge(other));
        assertSame(player, mind.prey());
        throwOff();
        assertSame(other, mind.intruder());
        pass(VultureTuning.DEFEND_RECOVER_SECONDS + 0.1f);
        assertEquals(State.STALK, mind.state());
        assertSame(other, mind.prey());
    }

    @Test
    void theOneInItsTalonsIsTakenAwayInsteadOfHome() {
        carry();
        assertTrue(mind.avenge(sheep));
        assertEquals(State.CARRY, mind.state());
        assertTrue(mind.guarding());
    }

    @Test
    void anotherInItsTalonsIsBroughtHomeFirst() {
        carry();
        assertFalse(mind.avenge(player));
        assertFalse(mind.guarding(), "still a meal");
        mind.delivered();
        pass(VultureTuning.DEFEND_RECOVER_SECONDS + 0.1f);
        assertSame(player, mind.prey());
    }

    @Test
    void theDeadAreForgotten() {
        pass(DT);
        mind.avenge(player);
        mind.forget(who -> who == player);
        assertFalse(mind.guarding());
        mind.lostPrey();
        assertEquals(State.SCOUT, mind.state());
    }
}
