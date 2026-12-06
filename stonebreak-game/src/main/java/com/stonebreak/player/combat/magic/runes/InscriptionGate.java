package com.stonebreak.player.combat.magic.runes;

/**
 * Whether the player's inscribing act counts. Inscribing is a mouse act; today dropping the rune
 * on the slot is enough ({@link #DROP}). Tracing the rune's sigil is the planned upgrade: a
 * gesture check replaces this gate without touching the pouch or the cast path.
 */
@FunctionalInterface
public interface InscriptionGate {

    /** Dropping a rune on a slot inscribes it. */
    InscriptionGate DROP = (rune, slot) -> true;

    boolean permits(RuneType rune, int slot);
}
