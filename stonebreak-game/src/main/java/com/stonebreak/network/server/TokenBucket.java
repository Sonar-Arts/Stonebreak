package com.stonebreak.network.server;

/**
 * Up to {@code capacity} in a burst, refilled continuously at {@code refillPerSecond}. Starts full. Time is supplied by the
 * caller (monotonic nanos), so rules are testable without sleeping. Not thread-safe.
 */
public final class TokenBucket {

    private final double capacity;
    private final double refillPerNano;
    private double tokens;
    private long lastNanos;
    private boolean started;

    public TokenBucket(double capacity, double refillPerSecond) {
        this.capacity = capacity;
        this.refillPerNano = refillPerSecond / 1_000_000_000d;
        this.tokens = capacity;
    }

    /** Takes {@code amount} if there is as much; false (nothing taken) otherwise. */
    public boolean tryTake(double amount, long nowNanos) {
        if (available(nowNanos) < amount) return false;
        tokens -= amount;
        return true;
    }

    public boolean tryTake(long nowNanos) {
        return tryTake(1d, nowNanos);
    }

    /** What could be taken at {@code nowNanos}. */
    public double available(long nowNanos) {
        if (started) {
            long elapsed = Math.max(0L, nowNanos - lastNanos);
            tokens = Math.min(capacity, tokens + elapsed * refillPerNano);
        }
        started = true;
        lastNanos = nowNanos;
        return tokens;
    }

    /** Fills it (a reset the owner decided on, e.g. after a server-issued teleport). */
    public void fill(long nowNanos) {
        tokens = capacity;
        lastNanos = nowNanos;
        started = true;
    }
}
