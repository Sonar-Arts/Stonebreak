package com.stonebreak.mobs.entities.runes;

import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.player.combat.magic.runes.RuneType;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.stonebreak.player.PlayerConstants.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class ElementEffectsTest {

    /** The casting player's id, credited with damage over time. */
    private static final int CASTER = 7;
    /** A hit of the caster's with nobody else around. */
    private static final RuneHit BY_CASTER = new RuneHit(null, CASTER, null);

    @Test
    void fireBurnsForAShareOfTheHit() {
        LivingEntity target = mock(LivingEntity.class);
        ElementEffects.of(RuneType.FIRE).apply(target, 20f, BY_CASTER);
        verify(target).applyStatusEffect(StatusEffectType.BURNING, RUNE_FIRE_BURN_DURATION,
                20f * RUNE_FIRE_BURN_DPS_FRACTION, CASTER);
    }

    @Test
    void waterSlows() {
        LivingEntity target = mock(LivingEntity.class);
        ElementEffects.of(RuneType.WATER).apply(target, 20f, BY_CASTER);
        verify(target).applyStatusEffect(StatusEffectType.CRIPPLE, RUNE_WATER_SLOW_DURATION, RUNE_WATER_SLOW_MAGNITUDE);
    }

    @Test
    void aCantripHitSlowsForLessAndAStrongSpellNoLonger() {
        LivingEntity cantrip = mock(LivingEntity.class);
        ElementEffects.of(RuneType.WATER).apply(cantrip, RUNE_BASE_DAMAGE / 4f, BY_CASTER);
        verify(cantrip).applyStatusEffect(StatusEffectType.CRIPPLE, RUNE_WATER_SLOW_DURATION / 4f,
                RUNE_WATER_SLOW_MAGNITUDE);
        LivingEntity strong = mock(LivingEntity.class);
        ElementEffects.of(RuneType.WATER).apply(strong, RUNE_BASE_DAMAGE * 3f, BY_CASTER);
        verify(strong).applyStatusEffect(StatusEffectType.CRIPPLE, RUNE_WATER_SLOW_DURATION, RUNE_WATER_SLOW_MAGNITUDE);
    }

    @Test
    void blightRotsLongerAndWeakerThanABurn() {
        LivingEntity target = mock(LivingEntity.class);
        ElementEffects.of(RuneType.BLIGHT).apply(target, 20f, BY_CASTER);
        verify(target).applyStatusEffect(StatusEffectType.BLIGHTED, RUNE_BLIGHT_ROT_DURATION,
                20f * RUNE_BLIGHT_ROT_DPS_FRACTION, CASTER); // the caster is credited with the rot's ticks
        assertTrue(RUNE_BLIGHT_ROT_DURATION > RUNE_FIRE_BURN_DURATION, "a rot outlasts a burn");
        assertTrue(RUNE_BLIGHT_ROT_DPS_FRACTION < RUNE_FIRE_BURN_DPS_FRACTION, "and bites less per second");
    }

    @Test
    void windPushesAwayFromWhereTheHitCame() {
        LivingEntity target = mock(LivingEntity.class);
        when(target.getPosition()).thenReturn(new Vector3d(5, 64, 0));
        ElementEffects.of(RuneType.WIND).apply(target, RUNE_BASE_DAMAGE, new RuneHit(null, CASTER, new Vector3d(2, 64, 0)));
        verify(target).applyKnockback(new Vector3f(3, 0, 0), RUNE_WIND_PUSH, RUNE_WIND_PUSH * RUNE_PUSH_LIFT);
        ElementEffects.of(RuneType.WIND).apply(target, RUNE_BASE_DAMAGE / 2, new RuneHit(null, CASTER, new Vector3d(2, 64, 0)));
        verify(target).applyKnockback(new Vector3f(3, 0, 0), RUNE_WIND_PUSH / 2, RUNE_WIND_PUSH / 2 * RUNE_PUSH_LIFT);
    }

    @Test
    void waterAlsoSoaksForItsFullTimeHoweverWeakTheHit() {
        LivingEntity target = mock(LivingEntity.class);
        ElementEffects.of(RuneType.WATER).apply(target, 20f, BY_CASTER);
        ElementEffects.of(RuneType.WATER).apply(target, RUNE_BASE_DAMAGE / 4f, BY_CASTER);
        verify(target, times(2)).applyStatusEffect(StatusEffectType.SOAKED, RUNE_WATER_SOAK_DURATION, 0f);
    }

    @Test
    void luminosityRevealsAndDoesNothingElse() {
        LivingEntity target = mock(LivingEntity.class);
        ElementEffects.of(RuneType.LUMINOSITY).apply(target, 20f, BY_CASTER);
        verify(target).applyStatusEffect(StatusEffectType.REVEALED, RUNE_LUMINOSITY_REVEAL_DURATION, 0f);
        verifyNoMoreInteractions(target);
    }

    @Test
    void kineticGrowsFromItsNearToItsFarMultiplierOverTheRange() {
        assertEquals(RUNE_KINETIC_NEAR_MULT, KineticReach.multiplier(0, 20), 1e-6f);
        assertEquals((RUNE_KINETIC_NEAR_MULT + RUNE_KINETIC_FAR_MULT) / 2, KineticReach.multiplier(10, 20), 1e-6f);
        assertEquals(RUNE_KINETIC_FAR_MULT, KineticReach.multiplier(20, 20), 1e-6f);
        assertEquals(RUNE_KINETIC_FAR_MULT, KineticReach.multiplier(30, 20), 1e-6f, "never past the far one");
        assertEquals(RUNE_KINETIC_NEAR_MULT, KineticReach.multiplier(5, 0), 1e-6f, "no range, no way to gather force");
        assertEquals(10f, KineticReach.damage(List.of(RuneType.FIRE), 10f, 20, 20), 1e-6f, "only Kinetic");
        assertEquals(10f * RUNE_KINETIC_FAR_MULT,
                KineticReach.damage(List.of(RuneType.FIRE, RuneType.KINETIC), 10f, 20, 20), 1e-5f, "fused too");
    }

    @Test
    void elementsWithNoEffectOfTheirOwnAndModifiersAddNothing() {
        assertSame(ElementEffect.NONE, ElementEffects.of(RuneType.KINETIC), "its identity is the hit itself");
        assertSame(ElementEffect.NONE, ElementEffects.of(RuneType.POWER));
        assertSame(ElementEffect.NONE, ElementEffects.of(null));
    }
}
