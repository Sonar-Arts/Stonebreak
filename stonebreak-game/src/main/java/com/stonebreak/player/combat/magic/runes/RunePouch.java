package com.stonebreak.player.combat.magic.runes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A player's runes, live: the one mutable holder around a {@link RunePouchSnapshot}. Saved
 * spellings fill themselves: after every change (a cast, a rest, a new spelling, a load) each
 * slot takes the runes its spelling still lacks from the pools, slot 1 first. Fresh (daily) runes
 * always go before stabilized (permanent) ones: a slot never holds a stabilized rune while a fresh
 * one of that kind sits in the pouch, so a cast spends a permanent rune only when no daily one is
 * left. Casting consumes a slot's runes;
 * redesigning a slot's spelling returns them. Rest itself is resolved elsewhere
 * ({@link RestResolver}) and committed with {@link #restore}.
 */
public final class RunePouch {

    private RunePouchSnapshot state = RunePouchSnapshot.EMPTY;
    /** /infinite runes (cheats): every spelling is armed and casts use up nothing. Never saved. */
    private boolean infinite;

    public RunePouchSnapshot snapshot() {
        return state;
    }

    public void restore(RunePouchSnapshot snapshot) {
        state = refilled(snapshot == null ? RunePouchSnapshot.EMPTY : snapshot.sanitized());
    }

    public int slotCount() {
        return state.slots().size();
    }

    /**
     * The slot as it can be cast now. With infinite runes every position of its spelling reads as
     * filled; the runes the player really has stay as they are in {@link #snapshot}.
     */
    public SpellSlot slot(int i) {
        SpellSlot slot = state.slot(i);
        if (!infinite || slot.isArmed() || !slot.hasPattern()) return slot;
        return new SpellSlot(slot.pattern(), Collections.nCopies(slot.pattern().size(), RuneOrigin.FRESH));
    }

    public boolean isInfinite() {
        return infinite;
    }

    public void setInfinite(boolean infinite) {
        this.infinite = infinite;
    }

    public RuneCounts pool(RuneOrigin origin) {
        return state.pool(origin);
    }

    /** The element of the chosen cantrip. */
    public RuneType cantrip() {
        return state.cantrip();
    }

    /**
     * Chooses the cantrip the cast key fires. Free and allowed anywhere; no runes move.
     * @return false (and nothing changes) when {@code element} is not an element rune
     */
    public boolean chooseCantrip(RuneType element) {
        if (!Cantrip.isElement(element)) return false;
        state = state.withCantrip(element);
        return true;
    }

    /** One rest per world day; a pouch that never rested may rest at once. */
    public boolean canRest(long today) {
        return state.lastRestDay() != today;
    }

    /**
     * The slot's runes are spent on a cast; its spelling stays and refills from the pools. Infinite
     * runes are never spent.
     */
    public void consume(int slot) {
        if (infinite) return;
        state = refilled(state.withSlot(slot, state.slot(slot).consumed()));
    }

    /**
     * Saves a new spelling (or none) into a slot. Runes already inscribed there go back to the
     * pools they came from, so redesigning never destroys runes; then every slot refills.
     */
    public void redesign(int slot, SpellPattern pattern) {
        SpellSlot s = state.slot(slot);
        RunePouchSnapshot next = state;
        for (RuneOrigin o : RuneOrigin.values()) {
            next = next.withPool(o, next.pool(o).plus(s.inscribed(o)));
        }
        state = refilled(next.withSlot(slot, pattern == null ? SpellSlot.EMPTY : SpellSlot.of(pattern)));
    }

    /**
     * Every saved spelling takes what it lacks from the pools, in slot order. Fresh runes come first:
     * a stabilized rune already in a slot is traded for a fresh one of its kind when the pouch has
     * one (it goes back to the stabilized pool), then empty positions take fresh, else stabilized.
     */
    static RunePouchSnapshot refilled(RunePouchSnapshot pouch) {
        RunePouchSnapshot next = pouch;
        for (int i = 0; i < next.slots().size(); i++) {
            SpellSlot slot = next.slot(i);
            if (!slot.hasPattern()) continue;
            List<RuneOrigin> fills = new ArrayList<>(slot.fills());
            for (int j = 0; j < fills.size(); j++) {
                RuneType type = slot.pattern().get(j);
                if (fills.get(j) == RuneOrigin.STABILIZED && next.pool(RuneOrigin.FRESH).get(type) > 0) {
                    fills.set(j, RuneOrigin.FRESH);
                    next = next.withPool(RuneOrigin.FRESH, next.pool(RuneOrigin.FRESH).minus(type, 1))
                            .withPool(RuneOrigin.STABILIZED, next.pool(RuneOrigin.STABILIZED).plus(type, 1));
                }
            }
            slot = new SpellSlot(slot.pattern(), fills);
            for (RuneType type : slot.pattern().runes()) {
                if (slot.openPositionFor(type) < 0) continue;
                RuneOrigin from = next.pool(RuneOrigin.FRESH).get(type) > 0 ? RuneOrigin.FRESH
                        : next.pool(RuneOrigin.STABILIZED).get(type) > 0 ? RuneOrigin.STABILIZED : null;
                if (from == null) continue;
                slot = slot.inscribe(type, from);
                next = next.withPool(from, next.pool(from).minus(type, 1));
            }
            next = next.withSlot(i, slot);
        }
        return next;
    }
}
