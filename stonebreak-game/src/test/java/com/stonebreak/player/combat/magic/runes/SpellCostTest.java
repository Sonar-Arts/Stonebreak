package com.stonebreak.player.combat.magic.runes;

import org.junit.jupiter.api.Test;

import static com.stonebreak.player.PlayerConstants.RUNE_MANA_FLOOR;
import static org.junit.jupiter.api.Assertions.assertEquals;

class SpellCostTest {

    @Test
    void intelligenceAboveTenDiscountsTheCost() {
        assertEquals(10f, SpellCost.manaPaid(10f, 10, 1f), 1e-5);
        assertEquals(10f, SpellCost.manaPaid(10f, 6, 1f), 1e-5, "low INT never surcharges");
        assertEquals(8f, SpellCost.manaPaid(10f, 20, 1f), 1e-5);
    }

    @Test
    void theCostNeverDropsBelowTheFloor() {
        assertEquals(RUNE_MANA_FLOOR, SpellCost.manaPaid(1f, 40, 0.1f), 1e-5);
    }

    @Test
    void resonanceMultipliesTheCost() {
        assertEquals(15f, SpellCost.manaPaid(10f, 10, 1.5f), 1e-5);
    }
}
