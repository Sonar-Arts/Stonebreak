package com.stonebreak.player.combat.magic.runes;

/**
 * Where an inscribed rune came from, so it can go back there. Only {@link #STABILIZED} counts
 * toward stabilized capacity; a later bought source would be one more constant that never does.
 */
public enum RuneOrigin {
    /** Generated at the last rest; fades at the next unless stabilized. */
    FRESH,
    /** In the permanent pool; never fades. */
    STABILIZED
}
