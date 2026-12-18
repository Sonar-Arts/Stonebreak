package com.stonebreak.player.combat.magic.runes;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static com.stonebreak.player.combat.magic.runes.RuneType.*;
import static org.junit.jupiter.api.Assertions.*;

class SpellPatternTest {

    @Test
    void aSpellingOpensWithAnElementAndMoreMayFollow() {
        assertNull(SpellPattern.validate(List.of(FIRE)));
        assertNull(SpellPattern.validate(List.of(FIRE, PROJECTILE, POWER, POWER)));
        assertNotNull(SpellPattern.validate(List.of()));
        assertNotNull(SpellPattern.validate(List.of(PROJECTILE, FIRE)), "element must come first");
        assertNull(SpellPattern.validate(List.of(FIRE, WATER)), "fused");
        assertNull(SpellPattern.validate(List.of(FIRE, PROJECTILE, ELECTRICITY, DURATION, RADIUS)), "chained");
        assertNotNull(SpellPattern.validate(java.util.Collections.nCopies(SpellPattern.MAX_RUNES + 1, FIRE)));
        assertNotNull(SpellPattern.validate(Arrays.asList(FIRE, null)));
    }

    @Test
    void costIsTheSumOfItsRunesAndRepeatsCount() {
        SpellPattern p = SpellPattern.of(WATER, DURATION, DURATION, RADIUS);
        assertEquals(5f + 3f + 3f + 3f, p.baseManaCost(), 1e-6);
        assertEquals(WATER, p.element());
        assertEquals(2, p.count(DURATION));
        assertEquals(4, p.size());
        assertEquals("Water + Duration + Duration + Radius", p.displayName());
    }

    @Test
    void anInvalidSpellingCannotBeBuilt() {
        assertThrows(IllegalArgumentException.class, () -> SpellPattern.of(PROJECTILE));
    }
}
