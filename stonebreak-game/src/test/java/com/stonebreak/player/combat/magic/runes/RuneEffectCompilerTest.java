package com.stonebreak.player.combat.magic.runes;

import com.stonebreak.player.combat.magic.SpellCast;
import org.junit.jupiter.api.Test;

import static com.stonebreak.player.PlayerConstants.*;
import static com.stonebreak.player.combat.magic.runes.RuneType.*;
import static org.junit.jupiter.api.Assertions.*;

class RuneEffectCompilerTest {

    private static RuneEffect compile(RuneType... runes) {
        return RuneEffectCompiler.compile(SpellPattern.of(runes), SpellCast.BASE, 0);
    }

    @Test
    void aBareElementBurstsAroundTheCaster() {
        RuneEffect e = compile(FIRE);
        assertFalse(e.isBolt());
        assertFalse(e.leavesZone());
        assertEquals(RUNE_SELF_BURST_RADIUS, e.radius(), 1e-5);
        assertEquals(RUNE_BASE_DAMAGE, e.damage(), 1e-4);
        assertEquals(FIRE, e.element());
    }

    @Test
    void eachModifierCopyScalesLinearly() {
        RuneEffect bolt = compile(FIRE, PROJECTILE, PROJECTILE);
        assertTrue(bolt.isBolt());
        assertEquals(2 * RUNE_PROJECTILE_RANGE_PER_COPY, bolt.range(), 1e-5);
        assertEquals(0f, bolt.radius(), 1e-5, "a bolt with no Radius hits one target");

        assertEquals(RUNE_BASE_DAMAGE * (1 + 2 * RUNE_POWER_PER_COPY), compile(FIRE, POWER, POWER).damage(), 1e-4);
        assertEquals(RUNE_SELF_BURST_RADIUS + RUNE_RADIUS_PER_COPY, compile(WATER, RADIUS).radius(), 1e-5);
    }

    @Test
    void durationLeavesAPulsingZoneOfAtLeastTheMinimumRadius() {
        RuneEffect zone = compile(WATER, PROJECTILE, DURATION);
        assertTrue(zone.leavesZone());
        assertEquals(RUNE_DURATION_PER_COPY, zone.zoneDuration(), 1e-5);
        assertEquals(RUNE_ZONE_MIN_RADIUS, zone.radius(), 1e-5);
        assertEquals(zone.damage() * RUNE_ZONE_PULSE_FRACTION, zone.pulseDamage(), 1e-4);
    }

    @Test
    void overloadWidensAndStrengthens() {
        RuneEffect plain = compile(FIRE);
        RuneEffect over = RuneEffectCompiler.compile(SpellPattern.of(FIRE), new SpellCast(1f, 1f, true, 0), 0);
        assertEquals(plain.damage() * RUNE_OVERLOAD_DAMAGE_MULT, over.damage(), 1e-4);
        assertEquals(plain.radius() * RUNE_OVERLOAD_RADIUS_MULT, over.radius(), 1e-4);
    }

    @Test
    void aCantripIsAWeakSingleTargetBoltScaledLikeASpell() {
        RuneEffect e = RuneEffectCompiler.compileCantrip(WATER, SpellCast.BASE, 0);
        assertEquals(WATER, e.element());
        assertTrue(e.isBolt());
        assertEquals(RUNE_CANTRIP_RANGE, e.range(), 1e-5);
        assertEquals(0f, e.radius(), 1e-5);
        assertFalse(e.leavesZone());
        assertEquals(RUNE_CANTRIP_DAMAGE, e.damage(), 1e-4);
        assertEquals(RUNE_CANTRIP_DAMAGE * (1f + ARCANIST_INT_SCALING * 10),
                RuneEffectCompiler.compileCantrip(FIRE, SpellCast.BASE, 10).damage(), 1e-4);
    }
}
