package com.stonebreak.network.server.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.stonebreak.player.combat.magic.SpellCast;
import com.stonebreak.player.combat.magic.runes.RuneCast;
import com.stonebreak.player.combat.magic.runes.RuneCone;
import com.stonebreak.player.combat.magic.runes.RuneEffect;
import com.stonebreak.player.combat.magic.runes.RuneEffectCompiler;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.player.combat.magic.runes.SpellPattern;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** The server's bounds on spell slots it compiles, and on cantrip hits a client reports. */
class RuneCastBoundsTest {

    private static final SpellCast PLAIN = new SpellCast(1f, 1f, false, 0);
    private static final SpellCast OVERLOADED = new SpellCast(1f, 1f, true, 0);

    private static RuneCast cast(SpellCast mods, int intelligence, RuneType... runes) {
        return RuneCast.of(1, new SpellPattern(List.of(runes)), mods, intelligence);
    }

    private static RuneCast stacked(RuneType element, RuneType modifier, SpellCast mods) {
        List<RuneType> runes = new ArrayList<>();
        runes.add(element);
        while (runes.size() < SpellPattern.MAX_RUNES) runes.add(modifier);
        return RuneCast.of(1, new SpellPattern(runes), mods, 20);
    }

    @Test
    void anOrdinarySpellPassesUnchanged() {
        RuneCast[] casts = {
                cast(PLAIN, 10, RuneType.FIRE, RuneType.PROJECTILE),
                cast(OVERLOADED, 20, RuneType.FIRE, RuneType.RADIUS, RuneType.POWER, RuneType.DURATION),
                cast(PLAIN, 10, RuneType.WATER, RuneType.DURATION),
                cast(PLAIN, 10, RuneType.FIRE, RuneType.DURATION, RuneType.ELECTRICITY, RuneType.PROJECTILE),
        };
        for (RuneCast c : casts) assertSame(c, CombatRules.boundRuneCast(c), c.pattern().displayName());
    }

    @Test
    void everyModifierStackedToTheNetworkLimitIsBounded() {
        for (RuneType modifier : RuneType.values()) {
            if (modifier.isElement()) continue;
            RuneCast bounded = CombatRules.boundRuneCast(stacked(RuneType.FIRE, modifier, OVERLOADED));
            for (RuneEffect e : bounded.plan().steps()) {
                String what = modifier + " " + e.form();
                assertTrue(e.radius() <= CombatRules.MAX_RUNE_RADIUS, what);
                assertTrue(e.linger() <= CombatRules.MAX_RUNE_LINGER, what);
                assertTrue(e.range() <= CombatRules.MAX_RUNE_RANGE, what);
                assertTrue(e.damage() <= CombatRules.MAX_RUNE_DAMAGE, what);
                assertTrue(e.pulseDamage() <= CombatRules.MAX_RUNE_DAMAGE, what);
                assertTrue(e.pierce() <= CombatRules.MAX_RUNE_PIERCE, what);
                assertTrue(e.knockback() <= CombatRules.MAX_RUNE_KNOCKBACK, what);
            }
        }
    }

    @Test
    void aStackedRadiusBurstIsHeldToTheRadiusBound() {
        RuneCast raw = stacked(RuneType.FIRE, RuneType.RADIUS, OVERLOADED);
        assertTrue(raw.plan().first().radius() > CombatRules.MAX_RUNE_RADIUS, "the exploit this guards");
        assertEquals(CombatRules.MAX_RUNE_RADIUS, CombatRules.boundRuneCast(raw).plan().first().radius());
    }

    @Test
    void aStreamSweepIsCappedAtItsShareOfTheHit() {
        List<RuneType> runes = new ArrayList<>(List.of(RuneType.FIRE, RuneType.DURATION));
        while (runes.size() < SpellPattern.MAX_RUNES) runes.add(RuneType.POWER);
        RuneCast raw = RuneCast.of(1, new SpellPattern(runes), OVERLOADED, 20);
        float cap = CombatRules.MAX_RUNE_DAMAGE * com.stonebreak.player.PlayerConstants.RUNE_STREAM_DAMAGE;
        assertEquals(com.stonebreak.player.combat.magic.runes.SpellStep.Form.STREAM, raw.plan().first().form());
        assertTrue(raw.plan().first().damage() > cap, "the exploit this guards");
        assertEquals(cap, CombatRules.boundRuneCast(raw).plan().first().damage());
    }

    @Test
    void theCantripCapIsTheClientsOwnFormulaAtItsStrongest() {
        var stats = new com.stonebreak.player.CharacterStats(null);
        int intelligence = stats.getIntelligence();
        for (RuneType element : RuneType.values()) {
            if (!element.isElement()) continue;
            float strongest = RuneEffectCompiler.compileCantrip(element, OVERLOADED, intelligence).damage();
            assertEquals(strongest, CombatRules.maxCantripDamage(element, stats));
            assertTrue(RuneEffectCompiler.compileCantrip(element, PLAIN, intelligence).damage() <= strongest);
        }
    }

    @Test
    void onlyTheCantripConesMaySweepAndNoHarderThanTheChannel() {
        var stats = new com.stonebreak.player.CharacterStats(null);
        for (RuneCone cone : RuneCone.values()) {
            float max = CombatRules.maxConeSweepDamage(cone, stats);
            if (cone == RuneCone.FLAME || cone == RuneCone.SPRAY) {
                // What ConeChannel sends: the cantrip's damage times the cone's share.
                float channel = RuneEffectCompiler.compileCantrip(cone.element(), OVERLOADED, stats.getIntelligence())
                        .damage() * cone.damageFraction();
                assertEquals(channel, max, cone.name());
            } else {
                assertEquals(0f, max, cone + " is a spell slot's stream, never a sweep intent");
            }
        }
        assertEquals(0f, CombatRules.maxConeSweepDamage(null, stats));
    }
}
