package com.stonebreak.player.combat.magic.runes;

import static com.stonebreak.player.PlayerConstants.ARCANIST_INT_DURATION_SCALING;
import static com.stonebreak.player.PlayerConstants.ARCANIST_INT_SCALING;
import static com.stonebreak.player.PlayerConstants.RUNE_BASE_DAMAGE;
import static com.stonebreak.player.PlayerConstants.RUNE_CANTRIP_DAMAGE;
import static com.stonebreak.player.PlayerConstants.RUNE_CANTRIP_RANGE;
import static com.stonebreak.player.PlayerConstants.RUNE_DURATION_PER_COPY;
import static com.stonebreak.player.PlayerConstants.RUNE_HELD_BOLT_INTERVAL;
import static com.stonebreak.player.PlayerConstants.RUNE_HELD_DAMAGE;
import static com.stonebreak.player.PlayerConstants.RUNE_HELD_MIN_INTERVAL;
import static com.stonebreak.player.PlayerConstants.RUNE_HELD_RING_INTERVAL;
import static com.stonebreak.player.PlayerConstants.RUNE_KNOCKBACK_PER_POWER;
import static com.stonebreak.player.PlayerConstants.RUNE_MAX_BOLTS;
import static com.stonebreak.player.PlayerConstants.RUNE_MAX_RING_BOLTS;
import static com.stonebreak.player.PlayerConstants.RUNE_MULTI_BOLT_DAMAGE;
import static com.stonebreak.player.PlayerConstants.RUNE_OVERLOAD_DAMAGE_MULT;
import static com.stonebreak.player.PlayerConstants.RUNE_OVERLOAD_RADIUS_MULT;
import static com.stonebreak.player.PlayerConstants.RUNE_PIERCE_PER_POWER;
import static com.stonebreak.player.PlayerConstants.RUNE_POWER_PER_COPY;
import static com.stonebreak.player.PlayerConstants.RUNE_PROJECTILE_RANGE_PER_COPY;
import static com.stonebreak.player.PlayerConstants.RUNE_RADIUS_PER_COPY;
import static com.stonebreak.player.PlayerConstants.RUNE_RANGE_PER_DURATION;
import static com.stonebreak.player.PlayerConstants.RUNE_RING_BOLTS;
import static com.stonebreak.player.PlayerConstants.RUNE_RING_BOLTS_PER_COPY;
import static com.stonebreak.player.PlayerConstants.RUNE_RING_BOLT_DAMAGE;
import static com.stonebreak.player.PlayerConstants.RUNE_RING_RANGE;
import static com.stonebreak.player.PlayerConstants.RUNE_SELF_BURST_RADIUS;
import static com.stonebreak.player.PlayerConstants.RUNE_STREAM_DAMAGE;
import static com.stonebreak.player.PlayerConstants.RUNE_STREAM_TICK;
import static com.stonebreak.player.PlayerConstants.RUNE_ZONE_MIN_RADIUS;
import static com.stonebreak.player.PlayerConstants.RUNE_ZONE_PULSE_FRACTION;
import static com.stonebreak.player.PlayerConstants.RUNE_ZONE_PULSE_INTERVAL;

import com.stonebreak.player.combat.magic.SpellCast;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns a spelling into numbers: {@link SpellGrammar} reads what each rune does from where it stands, this class says
 * how much. Each copy of a modifier adds the same increment (linear repeats). Cantrips compile here too
 * ({@link #compileCantrip}). Pure.
 */
public final class RuneEffectCompiler {

    private RuneEffectCompiler() {
    }

    public static SpellPlan compile(SpellPattern pattern, SpellCast cast, int intelligence) {
        List<RuneEffect> steps = new ArrayList<>();
        for (SpellStep step : SpellGrammar.parse(pattern)) {
            steps.add(effect(step, steps.isEmpty(), cast, intelligence));
        }
        return new SpellPlan(steps);
    }

    private static RuneEffect effect(SpellStep s, boolean opening, SpellCast cast, int intelligence) {
        float damage = scaledDamage(RUNE_BASE_DAMAGE * (1f + RUNE_POWER_PER_COPY * s.power()), cast, intelligence);
        float linger = s.linger() * RUNE_DURATION_PER_COPY * (1f + ARCANIST_INT_DURATION_SCALING * intelligence);
        // A stream leaves a hand, and only the opening step has one: further on it is a small held area.
        SpellStep.Form form = s.form() == SpellStep.Form.STREAM && !opening ? SpellStep.Form.BLAST : s.form();
        int bolts = 0, pierce = 0;
        float range = 0f, radius = 0f;
        float interval = RUNE_ZONE_PULSE_INTERVAL;
        switch (form) {
            case BOLT -> {
                bolts = Math.min(RUNE_MAX_BOLTS, s.bolts());
                range = RUNE_PROJECTILE_RANGE_PER_COPY + s.range() * RUNE_RANGE_PER_DURATION;
                radius = s.radius() * RUNE_RADIUS_PER_COPY;
                pierce = s.pierce() * RUNE_PIERCE_PER_POWER;
                if (bolts > 1) damage *= RUNE_MULTI_BOLT_DAMAGE;
                if (s.held()) {
                    damage *= RUNE_HELD_DAMAGE;
                    interval = RUNE_HELD_BOLT_INTERVAL;
                }
            }
            case RING -> {
                bolts = Math.min(RUNE_MAX_RING_BOLTS,
                        RUNE_RING_BOLTS + (s.radius() + s.bolts() - 2) * RUNE_RING_BOLTS_PER_COPY);
                range = RUNE_RING_RANGE + s.range() * RUNE_RANGE_PER_DURATION;
                pierce = s.pierce() * RUNE_PIERCE_PER_POWER;
                damage *= RUNE_RING_BOLT_DAMAGE;
                if (s.held()) {
                    damage *= RUNE_HELD_DAMAGE;
                    interval = RUNE_HELD_RING_INTERVAL;
                }
            }
            case STREAM -> {
                damage *= RUNE_STREAM_DAMAGE;
                interval = RUNE_STREAM_TICK;
            }
            case BURST, BLAST -> radius = RUNE_SELF_BURST_RADIUS + s.radius() * RUNE_RADIUS_PER_COPY;
        }
        if (linger > 0f) radius = Math.max(radius, RUNE_ZONE_MIN_RADIUS);
        if (cast.overloaded()) radius *= RUNE_OVERLOAD_RADIUS_MULT;
        if (s.held()) interval = Math.max(RUNE_HELD_MIN_INTERVAL, interval / s.hold());
        boolean pulses = linger > 0f || (s.held() && form == SpellStep.Form.BLAST);
        // A held volley's blasts pulse at their own pace: only the volleys come at the held interval.
        float pulseDamage = pulses ? damage * RUNE_ZONE_PULSE_FRACTION : 0f;
        return new RuneEffect(s.elements(), form, damage, bolts, range, pierce, radius, linger, pulseDamage, interval,
                s.held(), s.force() * RUNE_KNOCKBACK_PER_POWER);
    }

    /**
     * A cantrip of {@code element}: a weak single-target bolt with no zone. Its damage scales with
     * INT, Resonance and Overload exactly like a spelling's; Overload widens nothing (it has no area).
     */
    public static RuneEffect compileCantrip(RuneType element, SpellCast cast, int intelligence) {
        return RuneEffect.bolt(element, scaledDamage(RUNE_CANTRIP_DAMAGE, cast, intelligence), RUNE_CANTRIP_RANGE);
    }

    /** {@code base} damage after the caster's INT, the cast's Resonance multiplier and Overload. */
    private static float scaledDamage(float base, SpellCast cast, int intelligence) {
        return base
                * (1f + ARCANIST_INT_SCALING * intelligence)
                * cast.damageMult()
                * (cast.overloaded() ? RUNE_OVERLOAD_DAMAGE_MULT : 1f);
    }
}
