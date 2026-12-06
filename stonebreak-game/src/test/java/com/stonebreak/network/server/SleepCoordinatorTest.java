package com.stonebreak.network.server;

import com.openmason.engine.util.BlockPos;
import com.stonebreak.network.server.SleepCoordinator.Body;
import com.stonebreak.network.server.SleepCoordinator.Tick;
import com.stonebreak.network.server.SleepCoordinator.Use;
import com.stonebreak.world.TimeOfDay;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The sleep rules: beds work at night, and the night passes only once every live player sleeps. */
class SleepCoordinatorTest {

    private static final BlockPos BED = new BlockPos(10, 64, 10);
    private static final long NIGHT = TimeOfDay.MIDNIGHT;

    private static Body body(int id) {
        return new Body(id, 10.5, 64, 10.5, 20f, true); // lying in the bed's cell
    }

    private static Tick run(SleepCoordinator sleep, List<Body> bodies, int ticks) {
        Tick last = null;
        for (int i = 0; i < ticks; i++) {
            last = sleep.tick(bodies, NIGHT, p -> true);
            if (last.morning()) {
                return last;
            }
        }
        return last;
    }

    @Test
    void bedsOnlyWorkFromDuskToDawn() {
        SleepCoordinator sleep = new SleepCoordinator();
        assertEquals(Use.NOT_NIGHT, sleep.use(body(1), BED, TimeOfDay.NOON));
        assertEquals(Use.NOT_NIGHT, sleep.use(body(1), BED, TimeOfDay.DUSK - 1));
        assertFalse(sleep.isSleeping(1));
        assertEquals(Use.FELL_ASLEEP, sleep.use(body(1), BED, TimeOfDay.DUSK));
        assertTrue(sleep.isSleeping(1));
    }

    @Test
    void aLonePlayerSleepsThroughTheNightAfterTheDelay() {
        SleepCoordinator sleep = new SleepCoordinator();
        sleep.use(body(1), BED, NIGHT);
        List<Body> bodies = List.of(body(1));
        assertFalse(run(sleep, bodies, SleepCoordinator.FALL_ASLEEP_TICKS - 1).morning());
        Tick tick = sleep.tick(bodies, NIGHT, p -> true);
        assertTrue(tick.morning());
        assertEquals(List.of(1), tick.woken());
        assertFalse(sleep.isSleeping(1), "morning gets everyone up");
    }

    @Test
    void theNightWaitsUntilEveryPlayerSleeps() {
        SleepCoordinator sleep = new SleepCoordinator();
        BlockPos otherBed = new BlockPos(12, 64, 10);
        Body ben = new Body(2, 12.5, 64, 10.5, 20f, true); // in the other bed's cell
        List<Body> bodies = List.of(body(1), ben);
        sleep.use(body(1), BED, NIGHT);
        assertFalse(run(sleep, bodies, SleepCoordinator.FALL_ASLEEP_TICKS * 3).morning(),
            "one of two asleep never skips the night");
        assertTrue(sleep.isSleeping(1));

        sleep.use(ben, otherBed, NIGHT);
        assertTrue(run(sleep, bodies, SleepCoordinator.FALL_ASLEEP_TICKS).morning());
    }

    @Test
    void theDeadAndSpectatorsDoNotHoldTheNightBack() {
        SleepCoordinator sleep = new SleepCoordinator();
        Body watcher = new Body(2, 0, 64, 0, 20f, false);
        sleep.use(body(1), BED, NIGHT);
        assertEquals(1, SleepCoordinator.needed(List.of(body(1), watcher)));
        assertTrue(run(sleep, List.of(body(1), watcher), SleepCoordinator.FALL_ASLEEP_TICKS).morning());
    }

    @Test
    void walkingAwayBeingHurtOrLosingTheBedWakesASleeper() {
        SleepCoordinator sleep = new SleepCoordinator();
        sleep.use(body(1), BED, NIGHT);
        assertTrue(sleep.tick(List.of(body(1)), NIGHT, p -> true).woken().isEmpty(), "settled in the bed");
        Body moved = new Body(1, 10.5, 64, 10.5 + SleepCoordinator.LEAVE_DISTANCE + 0.1, 20f, true);
        assertEquals(List.of(1), sleep.tick(List.of(moved), NIGHT, p -> true).woken());
        assertFalse(sleep.isSleeping(1));

        sleep.use(body(1), BED, NIGHT);
        Body hurt = new Body(1, 10.5, 64, 10.5, 18f, true);
        assertEquals(List.of(1), sleep.tick(List.of(hurt), NIGHT, p -> true).woken());

        sleep.use(body(1), BED, NIGHT);
        assertEquals(List.of(1), sleep.tick(List.of(body(1)), NIGHT, p -> false).woken());
        assertFalse(sleep.isSleeping(1));
    }

    @Test
    void aNewSleeperHasAMomentToReachTheBed() {
        SleepCoordinator sleep = new SleepCoordinator();
        Body beside = new Body(1, 13.0, 64, 10.5, 20f, true); // still where it clicked from
        sleep.use(beside, BED, NIGHT);
        for (int i = 0; i < SleepCoordinator.SETTLE_TICKS; i++) {
            assertTrue(sleep.tick(List.of(beside), NIGHT, p -> true).woken().isEmpty(), "tick " + i);
        }
        assertEquals(List.of(1), sleep.tick(List.of(beside), NIGHT, p -> true).woken(), "never arrived");

        sleep.use(beside, BED, NIGHT);
        sleep.tick(List.of(beside), NIGHT, p -> true);
        assertTrue(sleep.tick(List.of(body(1)), NIGHT, p -> true).woken().isEmpty(), "arrived");
        assertEquals(List.of(1), sleep.tick(List.of(beside), NIGHT, p -> true).woken(), "then walked off");
    }

    @Test
    void usingTheBedAgainGetsUpAndRestartsTheCount() {
        SleepCoordinator sleep = new SleepCoordinator();
        List<Body> bodies = List.of(body(1));
        sleep.use(body(1), BED, NIGHT);
        run(sleep, bodies, SleepCoordinator.FALL_ASLEEP_TICKS - 1);
        assertEquals(Use.GOT_UP, sleep.use(body(1), BED, NIGHT));
        sleep.use(body(1), BED, NIGHT);
        assertFalse(sleep.tick(bodies, NIGHT, p -> true).morning(), "the delay starts over");
    }

    @Test
    void aPlayerWhoLeavesStopsCounting() {
        SleepCoordinator sleep = new SleepCoordinator();
        sleep.use(body(1), BED, NIGHT);
        sleep.use(body(2), BED, NIGHT);
        sleep.remove(2);
        assertEquals(1, sleep.sleeping());
        assertTrue(run(sleep, List.of(body(1)), SleepCoordinator.FALL_ASLEEP_TICKS).morning());
    }

    @Test
    void dawnOnItsOwnWakesSleepersWithoutSkipping() {
        SleepCoordinator sleep = new SleepCoordinator();
        sleep.use(body(1), BED, NIGHT);
        Tick tick = sleep.tick(List.of(body(1), body(2)), TimeOfDay.DAWN, p -> true);
        assertFalse(tick.morning());
        assertEquals(List.of(1), tick.woken());
    }

    @Test
    void morningIsDawnOfTheNextDay() {
        long day3Midnight = 3L * TimeOfDay.TICKS_PER_DAY + TimeOfDay.MIDNIGHT;
        assertEquals(4L * TimeOfDay.TICKS_PER_DAY, SleepCoordinator.nextMorning(day3Midnight));
        assertEquals(TimeOfDay.TICKS_PER_DAY, SleepCoordinator.nextMorning(TimeOfDay.DUSK));
        assertEquals(TimeOfDay.MAX_TOTAL_TICKS, SleepCoordinator.nextMorning(TimeOfDay.MAX_TOTAL_TICKS));
    }
}
