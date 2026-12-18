package com.stonebreak.player.combat.magic.runes;

import static com.stonebreak.player.PlayerConstants.RUNE_PROJECTILE_SPEED;

import java.util.List;

/** A whole spelling resolved into numbers: its steps in order, each going off where the one before it ended. */
public record SpellPlan(List<RuneEffect> steps) {

    public SpellPlan {
        if (steps.isEmpty()) throw new IllegalArgumentException("A spell has at least one step");
        steps = List.copyOf(steps);
    }

    public RuneEffect first() {
        return steps.get(0);
    }

    /** Whether any step lasts while the cast key is down. */
    public boolean held() {
        return steps.stream().anyMatch(RuneEffect::held);
    }

    /**
     * The longest the steps before the first held one can take, seconds: how long a caster may have to keep the key
     * down before there is anything to hold. 0 when the first step is held.
     */
    public float secondsToHeld() {
        float t = 0f;
        for (RuneEffect e : steps) {
            if (e.held()) return t;
            t += e.form().flies() ? e.range() / RUNE_PROJECTILE_SPEED : 0f;
            t += e.linger();
        }
        return t;
    }
}
