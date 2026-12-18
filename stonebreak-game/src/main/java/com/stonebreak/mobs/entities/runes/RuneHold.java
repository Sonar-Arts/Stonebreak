package com.stonebreak.mobs.entities.runes;

import static com.stonebreak.player.PlayerConstants.RUNE_HOLD_TIMEOUT;

import com.stonebreak.player.combat.magic.runes.RuneCast;

/**
 * The cast key of one caster's held spell, as the world simulating the spell knows it: down while the caster keeps
 * reporting it, let go when it says so, falls silent for {@value com.stonebreak.player.PlayerConstants#RUNE_HOLD_TIMEOUT}
 * s, or holds another cast. A caster holds one area at a time: a new one lets the old one go.
 */
public final class RuneHold {

    private static final long TIMEOUT_NANOS = (long) (RUNE_HOLD_TIMEOUT * 1e9);

    /** The spell last held; null before the first. */
    private RuneCast cast;
    private boolean down;
    private long lastReport;
    /** Counts the areas held, so only the newest one counts as held. */
    private int areas;

    /** A cast with something to hold starts: the key is down. */
    public void begin(RuneCast cast, long nowNanos) {
        this.cast = cast;
        down = true;
        lastReport = nowNanos;
    }

    /**
     * The caster's report on {@code castId}; one for another cast than the one held is stale and ignored. A release of
     * the held cast still lets it go after the key fell silent (a hitch or lag spike past the timeout): the spell's
     * further steps were paid for, so they must not be lost. Each cast is let go once.
     *
     * @return the spell this report let go, or null when it let none go
     */
    public RuneCast report(int castId, boolean holding, long nowNanos) {
        if (!holding && down && cast != null && cast.id() == castId) {
            down = false;
            lastReport = nowNanos;
            return cast;
        }
        if (!holding(castId, nowNanos)) return null;
        down = holding;
        lastReport = nowNanos;
        return holding ? null : cast;
    }

    /** Whether the key of {@code castId} is still down. */
    public boolean holding(int castId, long nowNanos) {
        return down && cast.id() == castId && nowNanos - lastReport <= TIMEOUT_NANOS;
    }

    /** The spell last held, or null. */
    public RuneCast cast() {
        return cast;
    }

    /** Takes the hold for a new area; pass the returned number to {@link #holdsArea}. */
    public int claimArea() {
        return ++areas;
    }

    /** Whether {@code area} (from {@link #claimArea}) is the newest one and its cast's key is still down. */
    public boolean holdsArea(int area, int castId, long nowNanos) {
        return area == areas && holding(castId, nowNanos);
    }
}
