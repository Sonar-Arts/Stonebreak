package com.stonebreak.player.combat.magic.runes;

import org.junit.jupiter.api.Test;

import static com.stonebreak.player.combat.magic.runes.RuneType.*;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Which spells need no free arm: only those whose every step is an area. */
class AreaSpellTest {

    private static boolean area(RuneType... runes) {
        return SpellGrammar.isAreaSpell(SpellPattern.of(runes));
    }

    @Test
    void burstsAndBlastsAreAreas() {
        assertTrue(area(FIRE), "a burst on the spot");
        assertTrue(area(FIRE, POWER), "a harder one");
        assertTrue(area(WIND, RADIUS));
        assertTrue(area(WATER, DURATION, RADIUS), "a held area");
        assertTrue(area(FIRE, RADIUS, WATER, RADIUS), "one after another");
    }

    @Test
    void anythingThatFliesOrSpraysIsNot() {
        assertFalse(area(FIRE, PROJECTILE));
        assertFalse(area(FIRE, PROJECTILE, RADIUS), "a bolt that explodes is still thrown");
        assertFalse(area(FIRE, RADIUS, PROJECTILE), "a ring of bolts");
        assertFalse(area(FIRE, DURATION), "a stream out of the hand");
        assertFalse(area(FIRE, RADIUS, WATER, PROJECTILE), "one bolt anywhere in it is enough");
    }
}
