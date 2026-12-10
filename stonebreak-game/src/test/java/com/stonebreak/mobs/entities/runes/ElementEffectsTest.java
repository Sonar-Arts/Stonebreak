package com.stonebreak.mobs.entities.runes;

import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.player.combat.magic.runes.RuneType;
import org.junit.jupiter.api.Test;

import static com.stonebreak.player.PlayerConstants.*;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ElementEffectsTest {

    /** The casting player's id, credited with damage over time. */
    private static final int CASTER = 7;

    @Test
    void fireBurnsForAShareOfTheHit() {
        LivingEntity target = mock(LivingEntity.class);
        ElementEffects.of(RuneType.FIRE).apply(target, 20f, CASTER);
        verify(target).applyStatusEffect(StatusEffectType.BURNING, RUNE_FIRE_BURN_DURATION,
                20f * RUNE_FIRE_BURN_DPS_FRACTION, CASTER);
    }

    @Test
    void waterSlows() {
        LivingEntity target = mock(LivingEntity.class);
        ElementEffects.of(RuneType.WATER).apply(target, 20f, CASTER);
        verify(target).applyStatusEffect(StatusEffectType.CRIPPLE, RUNE_WATER_SLOW_DURATION, RUNE_WATER_SLOW_MAGNITUDE);
    }

    @Test
    void aCantripHitSlowsForLessAndAStrongSpellNoLonger() {
        LivingEntity cantrip = mock(LivingEntity.class);
        ElementEffects.of(RuneType.WATER).apply(cantrip, RUNE_BASE_DAMAGE / 4f, CASTER);
        verify(cantrip).applyStatusEffect(StatusEffectType.CRIPPLE, RUNE_WATER_SLOW_DURATION / 4f,
                RUNE_WATER_SLOW_MAGNITUDE);
        LivingEntity strong = mock(LivingEntity.class);
        ElementEffects.of(RuneType.WATER).apply(strong, RUNE_BASE_DAMAGE * 3f, CASTER);
        verify(strong).applyStatusEffect(StatusEffectType.CRIPPLE, RUNE_WATER_SLOW_DURATION, RUNE_WATER_SLOW_MAGNITUDE);
    }

    @Test
    void blightRotsLongerAndWeakerThanABurn() {
        LivingEntity target = mock(LivingEntity.class);
        ElementEffects.of(RuneType.BLIGHT).apply(target, 20f, CASTER);
        verify(target).applyStatusEffect(StatusEffectType.BLIGHTED, RUNE_BLIGHT_ROT_DURATION,
                20f * RUNE_BLIGHT_ROT_DPS_FRACTION, CASTER); // the caster is credited with the rot's ticks
        assertTrue(RUNE_BLIGHT_ROT_DURATION > RUNE_FIRE_BURN_DURATION, "a rot outlasts a burn");
        assertTrue(RUNE_BLIGHT_ROT_DPS_FRACTION < RUNE_FIRE_BURN_DPS_FRACTION, "and bites less per second");
    }

    @Test
    void unauthoredElementsAndModifiersAddNothing() {
        assertSame(ElementEffect.NONE, ElementEffects.of(RuneType.WIND));
        assertSame(ElementEffect.NONE, ElementEffects.of(RuneType.POWER));
        assertSame(ElementEffect.NONE, ElementEffects.of(null));
        LivingEntity target = mock(LivingEntity.class);
        ElementEffects.of(RuneType.LUMINOSITY).apply(target, 20f, CASTER);
        verify(target, never()).applyStatusEffect(eq(StatusEffectType.BURNING), anyFloat(), anyFloat(), anyInt());
    }
}
