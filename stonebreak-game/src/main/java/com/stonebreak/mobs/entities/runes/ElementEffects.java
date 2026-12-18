package com.stonebreak.mobs.entities.runes;

import static com.stonebreak.player.PlayerConstants.RUNE_BASE_DAMAGE;
import static com.stonebreak.player.PlayerConstants.RUNE_BLIGHT_ROT_DPS_FRACTION;
import static com.stonebreak.player.PlayerConstants.RUNE_BLIGHT_ROT_DURATION;
import static com.stonebreak.player.PlayerConstants.RUNE_FIRE_BURN_DPS_FRACTION;
import static com.stonebreak.player.PlayerConstants.RUNE_FIRE_BURN_DURATION;
import static com.stonebreak.player.PlayerConstants.RUNE_PUSH_LIFT;
import static com.stonebreak.player.PlayerConstants.RUNE_WATER_SLOW_DURATION;
import static com.stonebreak.player.PlayerConstants.RUNE_WATER_SLOW_MAGNITUDE;
import static com.stonebreak.player.PlayerConstants.RUNE_WIND_PUSH;

import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.player.combat.magic.runes.RuneType;
import org.joml.Vector3f;

import java.util.EnumMap;
import java.util.Map;

/**
 * The on-hit effect of each rune element. Fire burns and Blight rots (both scaled by the hit; the
 * rot lasts longer and bites less per second), and Water slows (shorter for hits weaker than a base
 * spell, i.e. cantrips), and Wind pushes away; the rest deal plain arcane
 * damage until their effects are authored, each one a single entry here.
 */
public final class ElementEffects {

    private static final Map<RuneType, ElementEffect> EFFECTS = new EnumMap<>(RuneType.class);

    static {
        EFFECTS.put(RuneType.FIRE, (target, damage, credit, from) -> target.applyStatusEffect(
                StatusEffectType.BURNING, RUNE_FIRE_BURN_DURATION, damage * RUNE_FIRE_BURN_DPS_FRACTION, credit));
        // A hit weaker than a base rune spell (a cantrip) slows for proportionally less time.
        EFFECTS.put(RuneType.WATER, (target, damage, credit, from) -> target.applyStatusEffect(
                StatusEffectType.CRIPPLE, RUNE_WATER_SLOW_DURATION * strength(damage), RUNE_WATER_SLOW_MAGNITUDE));
        // The rot runs its full time (refreshed by each new hit) and only then is cleansed.
        EFFECTS.put(RuneType.BLIGHT, (target, damage, credit, from) -> target.applyStatusEffect(
                StatusEffectType.BLIGHTED, RUNE_BLIGHT_ROT_DURATION, damage * RUNE_BLIGHT_ROT_DPS_FRACTION, credit));
        // A gust shoves what it hits away from where it came, less for a hit weaker than a base spell.
        EFFECTS.put(RuneType.WIND, (target, damage, credit, from) -> {
            if (from == null) return;
            float push = RUNE_WIND_PUSH * strength(damage);
            target.applyKnockback(new Vector3f((float) (target.getPosition().x - from.x()), 0f,
                    (float) (target.getPosition().z - from.z())), push, push * RUNE_PUSH_LIFT);
        });
    }

    private ElementEffects() {
    }

    /** A hit's strength against a base rune spell's, capped at full: 1 for every spelling. */
    static float strength(float damage) {
        return Math.min(1f, Math.max(0f, damage) / RUNE_BASE_DAMAGE);
    }

    /** The effect of {@code element}; {@link ElementEffect#NONE} when it has none yet. */
    public static ElementEffect of(RuneType element) {
        return element == null ? ElementEffect.NONE : EFFECTS.getOrDefault(element, ElementEffect.NONE);
    }
}
