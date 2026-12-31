package com.stonebreak.util;

import java.util.function.LongSupplier;

/**
 * The clock that play goes by: cooldowns, rate limits, protection times, work budgets. It is {@link System#nanoTime}
 * unless a recording drives it ({@link #use}), one step per tick, so that a run can be repeated. Measurements of how
 * long something really took keep using {@code System.nanoTime}.
 */
public final class SimClock {

    private static volatile LongSupplier source;

    private SimClock() {
    }

    public static long nanoTime() {
        LongSupplier s = source;
        return s == null ? System.nanoTime() : s.getAsLong();
    }

    /** {@code systemNanos}, a {@link System#nanoTime} taken elsewhere (when a packet arrived), as this clock counts. */
    public static long at(long systemNanos) {
        LongSupplier s = source;
        return s == null ? systemNanos : s.getAsLong();
    }

    /** Time comes from {@code clock} from now on; null = the system's again. */
    public static void use(LongSupplier clock) {
        source = clock;
    }
}
