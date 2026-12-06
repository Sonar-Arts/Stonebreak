package com.stonebreak.player.combat.magic.runes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * An immutable multiset of runes: how many of each type. Used for the fresh and stable pools,
 * the rest plan and the daily batch. Counts are never negative.
 */
public final class RuneCounts {

    public static final RuneCounts EMPTY = new RuneCounts(new EnumMap<>(RuneType.class));

    private final EnumMap<RuneType, Integer> counts;

    private RuneCounts(EnumMap<RuneType, Integer> counts) {
        this.counts = counts;
    }

    /** Counts from a map; zero and negative entries are dropped. */
    public static RuneCounts of(Map<RuneType, Integer> source) {
        EnumMap<RuneType, Integer> m = new EnumMap<>(RuneType.class);
        source.forEach((t, n) -> {
            if (t != null && n != null && n > 0) m.put(t, n);
        });
        return m.isEmpty() ? EMPTY : new RuneCounts(m);
    }

    /** One rune of each listed type (repeats add up). */
    public static RuneCounts of(RuneType... runes) {
        RuneCounts c = EMPTY;
        for (RuneType t : runes) c = c.plus(t, 1);
        return c;
    }

    public int get(RuneType type) {
        return counts.getOrDefault(type, 0);
    }

    public int total() {
        int sum = 0;
        for (int n : counts.values()) sum += n;
        return sum;
    }

    public boolean isEmpty() {
        return counts.isEmpty();
    }

    public boolean contains(RuneCounts other) {
        for (RuneType t : RuneType.values()) {
            if (other.get(t) > get(t)) return false;
        }
        return true;
    }

    public RuneCounts plus(RuneType type, int n) {
        return with(type, get(type) + n);
    }

    /** Removes up to {@code n}; never goes below zero. */
    public RuneCounts minus(RuneType type, int n) {
        return with(type, Math.max(0, get(type) - n));
    }

    public RuneCounts plus(RuneCounts other) {
        RuneCounts c = this;
        for (Map.Entry<RuneType, Integer> e : other.counts.entrySet()) c = c.plus(e.getKey(), e.getValue());
        return c;
    }

    public RuneCounts minus(RuneCounts other) {
        RuneCounts c = this;
        for (Map.Entry<RuneType, Integer> e : other.counts.entrySet()) c = c.minus(e.getKey(), e.getValue());
        return c;
    }

    /** Each count limited to {@code max}. */
    public RuneCounts capEach(int max) {
        EnumMap<RuneType, Integer> m = new EnumMap<>(RuneType.class);
        counts.forEach((t, n) -> m.put(t, Math.min(n, max)));
        return of(m);
    }

    /** Every rune as its own list entry, in type order (for uniform picks). */
    public List<RuneType> expand() {
        List<RuneType> out = new ArrayList<>(total());
        counts.forEach((t, n) -> {
            for (int i = 0; i < n; i++) out.add(t);
        });
        return out;
    }

    public Map<RuneType, Integer> asMap() {
        return Collections.unmodifiableMap(counts);
    }

    private RuneCounts with(RuneType type, int n) {
        EnumMap<RuneType, Integer> m = new EnumMap<>(counts);
        if (n > 0) m.put(type, n);
        else m.remove(type);
        return m.isEmpty() ? EMPTY : new RuneCounts(m);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof RuneCounts other && counts.equals(other.counts);
    }

    @Override
    public int hashCode() {
        return counts.hashCode();
    }

    @Override
    public String toString() {
        return counts.toString();
    }
}
