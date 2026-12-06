package com.stonebreak.player.combat.magic.runes;

/**
 * A player's runes, live: the one mutable holder around a {@link RunePouchSnapshot}. Inscribing
 * moves a rune from its pool into a slot (irreversible, except that rest returns unconsumed
 * runes); casting consumes a slot's runes; redesigning a slot's spelling returns its runes.
 * Rest itself is resolved elsewhere ({@link RestResolver}) and committed with {@link #restore}.
 */
public final class RunePouch {

    /** What an inscribe attempt did. */
    public enum Inscribe { OK, NO_SPELLING, NOT_NEEDED, NO_RUNE, REFUSED }

    private RunePouchSnapshot state = RunePouchSnapshot.EMPTY;

    public RunePouchSnapshot snapshot() {
        return state;
    }

    public void restore(RunePouchSnapshot snapshot) {
        state = snapshot == null ? RunePouchSnapshot.EMPTY : snapshot.sanitized();
    }

    public int slotCount() {
        return state.slots().size();
    }

    public SpellSlot slot(int i) {
        return state.slot(i);
    }

    public RuneCounts pool(RuneOrigin origin) {
        return state.pool(origin);
    }

    /** One rest per world day; a pouch that never rested may rest at once. */
    public boolean canRest(long today) {
        return state.lastRestDay() != today;
    }

    /** Inscribes one {@code type} rune from the {@code origin} pool into slot {@code slot}. */
    public Inscribe inscribe(int slot, RuneType type, RuneOrigin origin, InscriptionGate gate) {
        SpellSlot s = state.slot(slot);
        if (!s.hasPattern()) return Inscribe.NO_SPELLING;
        if (s.openPositionFor(type) < 0) return Inscribe.NOT_NEEDED;
        if (state.pool(origin).get(type) <= 0) return Inscribe.NO_RUNE;
        if (!gate.permits(type, slot)) return Inscribe.REFUSED;
        state = state.withPool(origin, state.pool(origin).minus(type, 1))
                .withSlot(slot, s.inscribe(type, origin));
        return Inscribe.OK;
    }

    /** The slot's runes are spent on a cast; its spelling stays for re-arming. */
    public void consume(int slot) {
        state = state.withSlot(slot, state.slot(slot).consumed());
    }

    /**
     * Saves a new spelling (or none) into a slot. Runes already inscribed there go back to the
     * pools they came from, so redesigning never destroys runes.
     */
    public void redesign(int slot, SpellPattern pattern) {
        SpellSlot s = state.slot(slot);
        RunePouchSnapshot next = state;
        for (RuneOrigin o : RuneOrigin.values()) {
            next = next.withPool(o, next.pool(o).plus(s.inscribed(o)));
        }
        state = next.withSlot(slot, pattern == null ? SpellSlot.EMPTY : SpellSlot.of(pattern));
    }
}
