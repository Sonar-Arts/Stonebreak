package com.stonebreak.player.combat.magic.runes;

import com.stonebreak.gameplay.DamageDice;
import com.stonebreak.player.combat.magic.SpellCast;
import com.stonebreak.player.combat.magic.runes.SpellStep.Form;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.stonebreak.player.PlayerConstants.*;
import static com.stonebreak.player.combat.magic.runes.RuneType.*;
import static org.junit.jupiter.api.Assertions.*;

/** What each spelling does: the order of its runes decides. */
class RuneEffectCompilerTest {

    private static SpellPlan plan(RuneType... runes) {
        return RuneEffectCompiler.compile(SpellPattern.of(runes), SpellCast.BASE, 0);
    }

    /** The effect of a spelling of one step. */
    private static RuneEffect one(RuneType... runes) {
        SpellPlan plan = plan(runes);
        assertEquals(1, plan.steps().size());
        return plan.first();
    }

    @Test
    void aBareElementBurstsAroundTheCaster() {
        RuneEffect e = one(FIRE);
        assertEquals(Form.BURST, e.form());
        assertFalse(e.held());
        assertFalse(e.leavesZone());
        assertEquals(RUNE_SELF_BURST_RADIUS, e.radius(), 1e-5);
        assertEquals(RUNE_BASE_DAMAGE, e.damage(), 1e-4);
        assertEquals(List.of(FIRE), e.elements());
    }

    @Test
    void durationBeforeProjectileHoldsAndAfterItFliesFurther() {
        RuneEffect bolt = one(FIRE, PROJECTILE);
        RuneEffect far = one(FIRE, PROJECTILE, DURATION);
        RuneEffect held = one(FIRE, DURATION, PROJECTILE);
        for (RuneEffect e : List.of(bolt, far, held)) assertEquals(Form.BOLT, e.form());
        assertFalse(far.held());
        assertFalse(far.leavesZone());
        assertEquals(bolt.range() + RUNE_RANGE_PER_DURATION, far.range(), 1e-5);
        assertTrue(held.held());
        assertEquals(bolt.range(), held.range(), 1e-5);
        assertEquals(RUNE_HELD_BOLT_INTERVAL, held.interval(), 1e-5);
        assertEquals(RUNE_HELD_BOLT_INTERVAL / 2, one(FIRE, DURATION, DURATION, PROJECTILE).interval(), 1e-5);
    }

    @Test
    void moreProjectilesAreMoreBoltsAndRadiusFirstIsARing() {
        RuneEffect two = one(FIRE, PROJECTILE, PROJECTILE);
        assertEquals(2, two.bolts());
        assertEquals(RUNE_BASE_DAMAGE * RUNE_MULTI_BOLT_DAMAGE, two.damage(), 1e-4);

        RuneEffect exploding = one(FIRE, PROJECTILE, RADIUS);
        assertEquals(Form.BOLT, exploding.form());
        assertEquals(RUNE_RADIUS_PER_COPY, exploding.radius(), 1e-5);

        RuneEffect ring = one(FIRE, RADIUS, PROJECTILE);
        assertEquals(Form.RING, ring.form());
        assertEquals(RUNE_RING_BOLTS, ring.bolts());
        assertEquals(RUNE_RING_BOLTS + RUNE_RING_BOLTS_PER_COPY, one(FIRE, RADIUS, RADIUS, PROJECTILE).bolts());
        assertEquals(0f, ring.radius(), "its Radius counts the bolts");
        assertEquals(RUNE_RING_RANGE + RUNE_RANGE_PER_DURATION, one(FIRE, RADIUS, DURATION, PROJECTILE).range(), 1e-5);
    }

    @Test
    void durationBeforeRadiusHoldsAndAfterItStaysByItself() {
        RuneEffect held = one(ELECTRICITY, DURATION, RADIUS);
        assertTrue(held.heldArea());
        assertFalse(held.leavesZone());
        assertEquals(held.damage() * RUNE_ZONE_PULSE_FRACTION, held.pulseDamage(), 1e-4);

        RuneEffect stays = one(ELECTRICITY, RADIUS, DURATION, DURATION);
        assertFalse(stays.held());
        assertEquals(2 * RUNE_DURATION_PER_COPY, stays.linger(), 1e-5);
        assertEquals(held.radius(), stays.radius(), 1e-5);
    }

    @Test
    void powerBeforeTheShapeHurtsMoreAndAfterItIsForce() {
        assertEquals(RUNE_BASE_DAMAGE * (1 + 2 * RUNE_POWER_PER_COPY), one(FIRE, POWER, POWER).damage(), 1e-4);
        assertEquals(0, one(FIRE, POWER, PROJECTILE).pierce());
        RuneEffect piercing = one(FIRE, PROJECTILE, POWER);
        assertEquals(RUNE_BASE_DAMAGE, piercing.damage(), 1e-4);
        assertEquals(RUNE_PIERCE_PER_POWER, piercing.pierce());
        assertEquals(RUNE_KNOCKBACK_PER_POWER, one(FIRE, RADIUS, POWER).knockback(), 1e-5);
        RuneEffect blast = one(FIRE, PROJECTILE, RADIUS, POWER);
        assertEquals(0, blast.pierce(), "it acts on the nearest shape on its left");
        assertEquals(RUNE_KNOCKBACK_PER_POWER, blast.knockback(), 1e-5);
    }

    @Test
    void anElementAfterAModifierIsTheNextStepAndBesideAnotherItFuses() {
        SpellPlan plan = plan(FIRE, PROJECTILE, ELECTRICITY, DURATION, RADIUS);
        assertEquals(2, plan.steps().size());
        assertEquals(Form.BOLT, plan.first().form());
        assertEquals(List.of(FIRE), plan.first().elements());
        assertTrue(plan.steps().get(1).heldArea());
        assertEquals(List.of(ELECTRICITY), plan.steps().get(1).elements());
        assertTrue(plan.held());
        assertEquals(plan.first().range() / RUNE_PROJECTILE_SPEED, plan.secondsToHeld(), 1e-5);

        RuneEffect fused = one(FIRE, ELECTRICITY, PROJECTILE);
        assertEquals(List.of(FIRE, ELECTRICITY), fused.elements());
        assertEquals(RUNE_BASE_DAMAGE, fused.damage(), 1e-4, "shared, not doubled");
    }

    @Test
    void durationAloneStreamsFromTheHandAndFurtherOnIsAHeldArea() {
        assertEquals(Form.STREAM, one(FIRE, DURATION).form());
        assertTrue(one(FIRE, DURATION).held());
        assertTrue(plan(FIRE, PROJECTILE, WATER, DURATION).steps().get(1).heldArea(), "no hand there");
    }

    @Test
    void overloadWidensAndStrengthens() {
        RuneEffect plain = one(FIRE);
        RuneEffect over = RuneEffectCompiler.compile(SpellPattern.of(FIRE), new SpellCast(1f, 1f, true, 0), 0).first();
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
    }

    @Test
    void intIsAFlatModifierNotMoreDice() {
        for (int[] scoreAndModifier : new int[][]{{8, -1}, {10, 0}, {15, 2}, {20, 5}}) {
            RuneEffect spell = RuneEffectCompiler.compile(SpellPattern.of(FIRE), SpellCast.BASE, scoreAndModifier[0]).first();
            RuneEffect cantrip = RuneEffectCompiler.compileCantrip(FIRE, SpellCast.BASE, scoreAndModifier[0]);
            assertEquals(RUNE_BASE_DAMAGE, spell.damage(), 1e-4);
            assertEquals(RUNE_CANTRIP_DAMAGE, cantrip.damage(), 1e-4);
            assertEquals(scoreAndModifier[1], spell.intModifier());
            assertEquals(scoreAndModifier[1], cantrip.intModifier());
        }
    }

    @Test
    void theDiceEachKindOfSpellRolls() {
        assertEquals("2d12", dice(one(FIRE)));
        assertEquals("3d12", dice(one(FIRE, POWER)));
        assertEquals("4d12", dice(one(FIRE, POWER, POWER)));
        assertEquals("2d8", dice(one(FIRE, PROJECTILE, PROJECTILE)));
        assertEquals("1d12", dice(one(FIRE, RADIUS, PROJECTILE)));
        assertEquals("1d8", dice(one(FIRE, DURATION)), "a stream's sweep, over the cantrip's 1d6");
        assertEquals("1d8", DamageDice.near(one(FIRE, RADIUS, DURATION).pulseDamage()).toString());
        assertEquals("1d8", dice(RuneEffectCompiler.compileCantrip(WIND, SpellCast.BASE, 10)));
        assertEquals("1d6", DamageDice.near(RUNE_CANTRIP_DAMAGE * RuneCone.FLAME.damageFraction()).toString());
    }

    private static String dice(RuneEffect e) {
        return DamageDice.near(e.damage()).toString();
    }
}
