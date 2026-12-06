package com.stonebreak.player.combat.magic.runes;

import static com.stonebreak.player.PlayerConstants.RUNE_INT_DISCOUNT_PER_POINT;
import static com.stonebreak.player.PlayerConstants.RUNE_MANA_FLOOR;

/**
 * What a runic spell costs to cast. The base is the sum of its runes' costs; INT discounts it
 * with no cap, and a floor keeps cheap spells from going free (Runic Spelling, INT guardrail).
 */
public final class SpellCost {

    /** INT at which the discount starts. */
    static final int DISCOUNT_FROM_INT = 10;

    private SpellCost() {
    }

    /**
     * @param base        the spelling's base cost ({@link SpellPattern#baseManaCost()})
     * @param intelligence the caster's INT
     * @param passiveMult the caster's passive multiplier (Resonance's same-school echo)
     */
    public static float manaPaid(float base, int intelligence, float passiveMult) {
        float discount = RUNE_INT_DISCOUNT_PER_POINT * Math.max(0, intelligence - DISCOUNT_FROM_INT);
        return Math.max(RUNE_MANA_FLOOR, base * (1f - discount) * passiveMult);
    }
}
