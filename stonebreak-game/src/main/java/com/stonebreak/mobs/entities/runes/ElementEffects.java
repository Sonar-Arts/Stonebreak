package com.stonebreak.mobs.entities.runes;

import static com.stonebreak.player.PlayerConstants.RUNE_FIRE_BURN_DPS_FRACTION;
import static com.stonebreak.player.PlayerConstants.RUNE_FIRE_BURN_DURATION;
import static com.stonebreak.player.PlayerConstants.RUNE_WATER_SLOW_DURATION;
import static com.stonebreak.player.PlayerConstants.RUNE_WATER_SLOW_MAGNITUDE;

import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.player.combat.magic.runes.RuneType;

import java.util.EnumMap;
import java.util.Map;

/**
 * The on-hit effect of each rune element. Fire burns and Water slows; the rest deal plain arcane
 * damage until their effects are authored, each one a single entry here.
 */
public final class ElementEffects {

    private static final Map<RuneType, ElementEffect> EFFECTS = new EnumMap<>(RuneType.class);

    static {
        EFFECTS.put(RuneType.FIRE, (target, damage) -> target.applyStatusEffect(
                StatusEffectType.BURNING, RUNE_FIRE_BURN_DURATION, damage * RUNE_FIRE_BURN_DPS_FRACTION));
        EFFECTS.put(RuneType.WATER, (target, damage) -> target.applyStatusEffect(
                StatusEffectType.CRIPPLE, RUNE_WATER_SLOW_DURATION, RUNE_WATER_SLOW_MAGNITUDE));
    }

    private ElementEffects() {
    }

    /** The effect of {@code element}; {@link ElementEffect#NONE} when it has none yet. */
    public static ElementEffect of(RuneType element) {
        return element == null ? ElementEffect.NONE : EFFECTS.getOrDefault(element, ElementEffect.NONE);
    }
}
