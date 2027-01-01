package com.stonebreak.abi;

import com.stonebreak.abi.GameAbi.sbg_random;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.function.Function;
import java.util.random.RandomGenerator;

/**
 * Lends a Java generator to libstonebreak ({@code sbg_random}) for one call, on the calling thread: what is rolled there comes from the same stream
 * as ever, one {@code nextInt(bound)} or {@code nextFloat()} at a time.
 */
public final class Dice {

    private static final ThreadLocal<Dice> NOW = new ThreadLocal<>();
    private static final MemorySegment RANDOM = sbg_random.allocate(Arena.global());

    static {
        sbg_random.set_user(RANDOM, MemorySegment.NULL);
        sbg_random.set_next_int(RANDOM, GameAbi.sbg_next_int_fn.pointer((user, bound) -> {
            Dice now = NOW.get();
            try {
                return now.random.nextInt(bound);
            } catch (RuntimeException e) {
                return now.failed(e);
            }
        }, Arena.global()));
        sbg_random.set_next_float(RANDOM, GameAbi.sbg_next_float_fn.pointer(user -> {
            Dice now = NOW.get();
            try {
                return now.random.nextFloat();
            } catch (RuntimeException e) {
                return now.failed(e);
            }
        }, Arena.global()));
    }

    private final RandomGenerator random;
    private RuntimeException failure;

    private Dice(RandomGenerator random) {
        this.random = random;
    }

    private int failed(RuntimeException e) {
        if (failure == null) failure = e;
        return 0;
    }

    /** A {@code sbg_random} that stays, over {@code random}; for tests, which give all rolls one source. */
    public static MemorySegment lasting(RandomGenerator random) {
        Arena forever = Arena.global();
        MemorySegment made = sbg_random.allocate(forever);
        sbg_random.set_user(made, MemorySegment.NULL);
        sbg_random.set_next_int(made, GameAbi.sbg_next_int_fn.pointer((user, bound) -> random.nextInt(bound), forever));
        sbg_random.set_next_float(made, GameAbi.sbg_next_float_fn.pointer(user -> random.nextFloat(), forever));
        return made;
    }

    /** Runs {@code call} with a {@code sbg_random}. What the generator throws is thrown again when the call is back. */
    public static <T> T lend(RandomGenerator random, Function<MemorySegment, T> call) {
        Dice before = NOW.get(), now = new Dice(random);
        NOW.set(now);
        T result;
        try {
            result = call.apply(RANDOM);
        } finally {
            NOW.set(before);
        }
        if (now.failure != null) throw now.failure;
        return result;
    }
}
