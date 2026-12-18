package com.stonebreak.mobs.entities.runes;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.stonebreak.player.PlayerConstants;
import com.stonebreak.player.combat.magic.SpellCast;
import com.stonebreak.player.combat.magic.runes.RuneCast;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.player.combat.magic.runes.SpellPattern;
import org.junit.jupiter.api.Test;

/** The held cast key as the simulating world sees it: reports, release, timeout. */
class RuneHoldTest {

    private static final long TIMEOUT = (long) (PlayerConstants.RUNE_HOLD_TIMEOUT * 1e9);

    private static RuneCast stream(int id) {
        return RuneCast.of(id, SpellPattern.of(RuneType.FIRE, RuneType.DURATION, RuneType.ELECTRICITY,
                RuneType.PROJECTILE), new SpellCast(1f, 1f, false, 0), 10);
    }

    @Test
    void aReleaseLetsTheHeldCastGoOnce() {
        RuneHold hold = new RuneHold();
        RuneCast cast = stream(3);
        hold.begin(cast, 0L);
        assertNull(hold.report(3, true, 100L));
        assertSame(cast, hold.report(3, false, 200L));
        assertNull(hold.report(3, false, 300L), "let go once");
        assertFalse(hold.holding(3, 300L));
    }

    @Test
    void aReleaseThatArrivesAfterTheTimeoutStillLetsTheCastGo() {
        RuneHold hold = new RuneHold();
        RuneCast cast = stream(3);
        hold.begin(cast, 0L);
        long late = TIMEOUT * 3; // a hitch: the key fell silent past the timeout
        assertFalse(hold.holding(3, late), "the hold timed out");
        assertSame(cast, hold.report(3, false, late), "its further steps still go off");
        assertNull(hold.report(3, false, late + 1), "and only once");
    }

    @Test
    void aLateKeyDownDoesNotReviveATimedOutHold() {
        RuneHold hold = new RuneHold();
        hold.begin(stream(3), 0L);
        assertNull(hold.report(3, true, TIMEOUT * 3));
        assertFalse(hold.holding(3, TIMEOUT * 3));
    }

    @Test
    void aReportForAnotherCastIsStale() {
        RuneHold hold = new RuneHold();
        RuneCast cast = stream(3);
        hold.begin(cast, 0L);
        assertNull(hold.report(2, false, 100L));
        assertTrue(hold.holding(3, 100L));
        hold.begin(stream(4), 200L);
        assertNull(hold.report(3, false, 300L), "a release of the cast the new one replaced");
        assertTrue(hold.holding(4, 300L));
    }
}
