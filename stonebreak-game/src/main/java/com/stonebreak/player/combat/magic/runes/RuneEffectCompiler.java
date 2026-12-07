package com.stonebreak.player.combat.magic.runes;

import static com.stonebreak.player.PlayerConstants.ARCANIST_INT_DURATION_SCALING;
import static com.stonebreak.player.PlayerConstants.ARCANIST_INT_SCALING;
import static com.stonebreak.player.PlayerConstants.RUNE_BASE_DAMAGE;
import static com.stonebreak.player.PlayerConstants.RUNE_CANTRIP_DAMAGE;
import static com.stonebreak.player.PlayerConstants.RUNE_CANTRIP_RANGE;
import static com.stonebreak.player.PlayerConstants.RUNE_DURATION_PER_COPY;
import static com.stonebreak.player.PlayerConstants.RUNE_OVERLOAD_DAMAGE_MULT;
import static com.stonebreak.player.PlayerConstants.RUNE_OVERLOAD_RADIUS_MULT;
import static com.stonebreak.player.PlayerConstants.RUNE_POWER_PER_COPY;
import static com.stonebreak.player.PlayerConstants.RUNE_PROJECTILE_RANGE_PER_COPY;
import static com.stonebreak.player.PlayerConstants.RUNE_RADIUS_PER_COPY;
import static com.stonebreak.player.PlayerConstants.RUNE_SELF_BURST_RADIUS;
import static com.stonebreak.player.PlayerConstants.RUNE_ZONE_MIN_RADIUS;
import static com.stonebreak.player.PlayerConstants.RUNE_ZONE_PULSE_FRACTION;

import com.stonebreak.player.combat.magic.SpellCast;

/**
 * Turns a spelling into a {@link RuneEffect}. The element sets what it is; each modifier copy
 * adds the same increment (linear repeats):
 * <ul>
 *   <li>Projectile: the spell flies as an aimed bolt; each copy adds range. Without it, the
 *       spell bursts around the caster.</li>
 *   <li>Radius: each copy widens the area. A bolt without Radius hits one target.</li>
 *   <li>Duration: each copy adds seconds of a lingering, pulsing zone where it lands.</li>
 *   <li>Power: each copy adds damage.</li>
 * </ul>
 * Modifier order is kept in the spelling but does not change the effect yet. Cantrips compile
 * here too ({@link #compileCantrip}). Pure.
 */
public final class RuneEffectCompiler {

    private RuneEffectCompiler() {
    }

    public static RuneEffect compile(SpellPattern pattern, SpellCast cast, int intelligence) {
        int projectile = pattern.count(RuneType.PROJECTILE);
        int radiusCopies = pattern.count(RuneType.RADIUS);
        int duration = pattern.count(RuneType.DURATION);
        int power = pattern.count(RuneType.POWER);

        float damage = scaledDamage(RUNE_BASE_DAMAGE * (1f + RUNE_POWER_PER_COPY * power), cast, intelligence);

        float range = projectile * RUNE_PROJECTILE_RANGE_PER_COPY;
        float radius = (projectile > 0 ? 0f : RUNE_SELF_BURST_RADIUS) + radiusCopies * RUNE_RADIUS_PER_COPY;
        float zoneDuration = duration * RUNE_DURATION_PER_COPY * (1f + ARCANIST_INT_DURATION_SCALING * intelligence);
        if (zoneDuration > 0f) {
            radius = Math.max(radius, RUNE_ZONE_MIN_RADIUS);
        }
        if (cast.overloaded()) {
            radius *= RUNE_OVERLOAD_RADIUS_MULT;
        }
        float pulseDamage = zoneDuration > 0f ? damage * RUNE_ZONE_PULSE_FRACTION : 0f;
        return new RuneEffect(pattern.element(), damage, range, radius, zoneDuration, pulseDamage);
    }

    /**
     * A cantrip of {@code element}: a weak single-target bolt with no zone. Its damage scales with
     * INT, Resonance and Overload exactly like a spelling's; Overload widens nothing (it has no area).
     */
    public static RuneEffect compileCantrip(RuneType element, SpellCast cast, int intelligence) {
        float damage = scaledDamage(RUNE_CANTRIP_DAMAGE, cast, intelligence);
        return new RuneEffect(element, damage, RUNE_CANTRIP_RANGE, 0f, 0f, 0f);
    }

    /** {@code base} damage after the caster's INT, the cast's Resonance multiplier and Overload. */
    private static float scaledDamage(float base, SpellCast cast, int intelligence) {
        return base
                * (1f + ARCANIST_INT_SCALING * intelligence)
                * cast.damageMult()
                * (cast.overloaded() ? RUNE_OVERLOAD_DAMAGE_MULT : 1f);
    }
}
