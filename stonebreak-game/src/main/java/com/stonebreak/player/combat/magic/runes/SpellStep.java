package com.stonebreak.player.combat.magic.runes;

import java.util.List;

/**
 * One step of a spelling, as {@link SpellGrammar} read it: what it is made of, its shape, and how many modifier copies
 * stand where. Counts only; {@link RuneEffectCompiler} turns them into numbers.
 *
 * @param elements    the step's elements, at least one; more than one when they stand side by side (fused)
 * @param form        the step's shape
 * @param bolts       Projectile copies
 * @param radius      Radius copies
 * @param hold        Duration copies before the shape (or with none): the step is held, more copies repeat faster
 * @param range       Duration copies after Projectile: further flight
 * @param linger      Duration copies after Radius: the area stays by itself
 * @param power       Power copies before the shape (or with none): damage
 * @param pierce      Power copies after Projectile: punches through
 * @param force       Power copies after Radius: throws back (Kinetic: pulls in)
 */
public record SpellStep(List<RuneType> elements, Form form, int bolts, int radius, int hold, int range, int linger,
                        int power, int pierce, int force) {

    /** What a step does where it goes off. */
    public enum Form {
        /** No shape rune: a burst on the spot. */
        BURST,
        /** No shape rune, held: a cone out of the caster's hand. */
        STREAM,
        /** Projectile first: aimed bolts (with Radius after it, they explode where they land). */
        BOLT,
        /** Radius first: an area. */
        BLAST,
        /** Radius, then Projectile: bolts in every direction. */
        RING;

        /** Whether the step flies. */
        public boolean flies() {
            return this == BOLT || this == RING;
        }

        /** Whether the step strikes an area where it stands: nothing is aimed or thrown. */
        public boolean isArea() {
            return this == BURST || this == BLAST;
        }
    }

    public SpellStep {
        elements = List.copyOf(elements);
    }

    public boolean held() {
        return hold > 0;
    }
}
