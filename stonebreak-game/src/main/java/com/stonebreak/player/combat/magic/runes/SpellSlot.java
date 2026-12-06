package com.stonebreak.player.combat.magic.runes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * One spell slot: a saved spelling and the runes inscribed into it so far. Each position of the
 * spelling is empty ({@code null}) or holds an inscribed rune, remembered by origin so it can go
 * back to its pool. The slot is armed once every position is filled; casting consumes the runes
 * and keeps the spelling, so the pouch re-arms the slot from matching runes ({@link RunePouch}).
 * Immutable: every change returns a new slot.
 *
 * @param pattern the saved spelling, or null for a slot with none
 * @param fills   per position of the spelling, the inscribed rune's origin or null
 */
public record SpellSlot(SpellPattern pattern, List<RuneOrigin> fills) {

    public static final SpellSlot EMPTY = new SpellSlot(null, List.of());

    public SpellSlot {
        int size = pattern == null ? 0 : pattern.size();
        List<RuneOrigin> copy = new ArrayList<>(Collections.nCopies(size, (RuneOrigin) null));
        if (fills != null) {
            for (int i = 0; i < Math.min(size, fills.size()); i++) copy.set(i, fills.get(i));
        }
        fills = Collections.unmodifiableList(copy);
    }

    /** A slot holding {@code pattern} with nothing inscribed. */
    public static SpellSlot of(SpellPattern pattern) {
        return new SpellSlot(pattern, null);
    }

    public boolean hasPattern() {
        return pattern != null;
    }

    public boolean isArmed() {
        return pattern != null && !fills.contains(null);
    }

    public int filledCount() {
        int n = 0;
        for (RuneOrigin o : fills) if (o != null) n++;
        return n;
    }

    /** The first empty position that needs {@code type}, or -1. */
    public int openPositionFor(RuneType type) {
        if (pattern == null) return -1;
        for (int i = 0; i < pattern.size(); i++) {
            if (fills.get(i) == null && pattern.get(i) == type) return i;
        }
        return -1;
    }

    /** The slot with one {@code type} rune inscribed; the caller checked {@link #openPositionFor}. */
    public SpellSlot inscribe(RuneType type, RuneOrigin origin) {
        int at = openPositionFor(type);
        if (at < 0) throw new IllegalStateException("No open position for " + type);
        List<RuneOrigin> next = new ArrayList<>(fills);
        next.set(at, origin);
        return new SpellSlot(pattern, next);
    }

    /** The slot after casting: the runes are used up, the spelling stays. */
    public SpellSlot consumed() {
        return new SpellSlot(pattern, null);
    }

    /** The inscribed runes of one origin, for returning them to their pool. */
    public RuneCounts inscribed(RuneOrigin origin) {
        RuneCounts c = RuneCounts.EMPTY;
        for (int i = 0; i < fills.size(); i++) {
            if (fills.get(i) == origin) c = c.plus(pattern.get(i), 1);
        }
        return c;
    }
}
