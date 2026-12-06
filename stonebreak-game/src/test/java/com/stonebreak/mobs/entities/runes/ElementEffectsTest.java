package com.stonebreak.mobs.entities.runes;

import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.player.combat.magic.runes.RuneType;
import org.junit.jupiter.api.Test;

import static com.stonebreak.player.PlayerConstants.*;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ElementEffectsTest {

    @Test
    void fireBurnsForAShareOfTheHit() {
        LivingEntity target = mock(LivingEntity.class);
        ElementEffects.of(RuneType.FIRE).apply(target, 20f);
        verify(target).applyStatusEffect(StatusEffectType.BURNING, RUNE_FIRE_BURN_DURATION,
                20f * RUNE_FIRE_BURN_DPS_FRACTION);
    }

    @Test
    void waterSlows() {
        LivingEntity target = mock(LivingEntity.class);
        ElementEffects.of(RuneType.WATER).apply(target, 20f);
        verify(target).applyStatusEffect(StatusEffectType.CRIPPLE, RUNE_WATER_SLOW_DURATION, RUNE_WATER_SLOW_MAGNITUDE);
    }

    @Test
    void unauthoredElementsAndModifiersAddNothing() {
        assertSame(ElementEffect.NONE, ElementEffects.of(RuneType.WIND));
        assertSame(ElementEffect.NONE, ElementEffects.of(RuneType.POWER));
        assertSame(ElementEffect.NONE, ElementEffects.of(null));
        LivingEntity target = mock(LivingEntity.class);
        ElementEffects.of(RuneType.LUMINOSITY).apply(target, 20f);
        verify(target, never()).applyStatusEffect(eq(StatusEffectType.BURNING), anyFloat(), anyFloat());
    }
}
