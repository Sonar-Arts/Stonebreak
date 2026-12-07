package com.stonebreak.player.combat.magic.runes;

import com.stonebreak.player.PlayerConstants;

import java.util.ArrayList;
import java.util.List;

/**
 * Everything a player's runes are, as one immutable value: what is saved, what rest resolves,
 * and what the pouch swaps in and out.
 *
 * @param fresh       runes from the last rest's batch, not yet inscribed
 * @param stable      the permanent pool (stabilized runes), not yet inscribed
 * @param slots       the spell slots, always {@link PlayerConstants#RUNE_SPELL_SLOTS} of them
 * @param lastRestDay the world day of the last rest, or {@link #NEVER_RESTED}
 * @param cantrip     the element of the chosen cantrip (cast for mana, never for runes)
 */
public record RunePouchSnapshot(RuneCounts fresh, RuneCounts stable, List<SpellSlot> slots, long lastRestDay,
                                RuneType cantrip) {

    public static final long NEVER_RESTED = -1L;
    /** A sanity bound on one rune count in a save, not a game rule. */
    public static final int MAX_COUNT = 999;
    /**
     * A storage guard on one saved spelling, so a report cannot be padded without end. Not a cap
     * on spelling design: mana cost is what limits a spelling's length in play.
     */
    static final int MAX_STORED_PATTERN = 64;

    public static final RunePouchSnapshot EMPTY =
            new RunePouchSnapshot(RuneCounts.EMPTY, RuneCounts.EMPTY, emptySlots(), NEVER_RESTED);

    public RunePouchSnapshot {
        fresh = fresh == null ? RuneCounts.EMPTY : fresh;
        stable = stable == null ? RuneCounts.EMPTY : stable;
        slots = slots == null ? emptySlots() : List.copyOf(slots);
        cantrip = Cantrip.isElement(cantrip) ? cantrip : Cantrip.DEFAULT_ELEMENT;
    }

    /** A pouch with the default cantrip. */
    public RunePouchSnapshot(RuneCounts fresh, RuneCounts stable, List<SpellSlot> slots, long lastRestDay) {
        this(fresh, stable, slots, lastRestDay, Cantrip.DEFAULT_ELEMENT);
    }

    public SpellSlot slot(int i) {
        return slots.get(i);
    }

    /** Runes of {@code origin} not inscribed anywhere. */
    public RuneCounts pool(RuneOrigin origin) {
        return origin == RuneOrigin.STABILIZED ? stable : fresh;
    }

    /**
     * Stabilized runes held, inscribed ones included: inscribing a stable rune does not free
     * capacity; casting it does.
     */
    public int stabilizedHeld() {
        int n = stable.total();
        for (SpellSlot s : slots) n += s.inscribed(RuneOrigin.STABILIZED).total();
        return n;
    }

    public RunePouchSnapshot withFresh(RuneCounts c) {
        return new RunePouchSnapshot(c, stable, slots, lastRestDay, cantrip);
    }

    public RunePouchSnapshot withStable(RuneCounts c) {
        return new RunePouchSnapshot(fresh, c, slots, lastRestDay, cantrip);
    }

    public RunePouchSnapshot withPool(RuneOrigin origin, RuneCounts c) {
        return origin == RuneOrigin.STABILIZED ? withStable(c) : withFresh(c);
    }

    public RunePouchSnapshot withSlot(int i, SpellSlot slot) {
        List<SpellSlot> next = new ArrayList<>(slots);
        next.set(i, slot);
        return new RunePouchSnapshot(fresh, stable, next, lastRestDay, cantrip);
    }

    public RunePouchSnapshot withSlots(List<SpellSlot> next) {
        return new RunePouchSnapshot(fresh, stable, next, lastRestDay, cantrip);
    }

    public RunePouchSnapshot withLastRestDay(long day) {
        return new RunePouchSnapshot(fresh, stable, slots, day, cantrip);
    }

    /** The cantrip set to {@code element}; a modifier or null means the default. */
    public RunePouchSnapshot withCantrip(RuneType element) {
        return new RunePouchSnapshot(fresh, stable, slots, lastRestDay, element);
    }

    /**
     * This snapshot made safe to store: counts clamped, exactly the configured number of slots,
     * oversized spellings dropped. Never refuses: a bad pouch is cleaned, not rejected, so it can
     * never block the rest of a progression save.
     */
    public RunePouchSnapshot sanitized() {
        List<SpellSlot> clean = new ArrayList<>(PlayerConstants.RUNE_SPELL_SLOTS);
        for (int i = 0; i < PlayerConstants.RUNE_SPELL_SLOTS; i++) {
            SpellSlot s = i < slots.size() ? slots.get(i) : null;
            boolean keep = s != null && s.pattern() != null && s.pattern().size() <= MAX_STORED_PATTERN;
            clean.add(keep ? s : SpellSlot.EMPTY);
        }
        long day = lastRestDay < NEVER_RESTED ? NEVER_RESTED : lastRestDay;
        return new RunePouchSnapshot(fresh.capEach(MAX_COUNT), stable.capEach(MAX_COUNT), clean, day, cantrip);
    }

    private static List<SpellSlot> emptySlots() {
        List<SpellSlot> s = new ArrayList<>(PlayerConstants.RUNE_SPELL_SLOTS);
        for (int i = 0; i < PlayerConstants.RUNE_SPELL_SLOTS; i++) s.add(SpellSlot.EMPTY);
        return List.copyOf(s);
    }

}
