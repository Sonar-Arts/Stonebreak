package com.stonebreak.player.combat.magic.runes;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads a spelling left to right, the way a roman numeral is read: where a rune stands decides what it does.
 * <ul>
 *   <li>An element starts a step. Elements side by side fuse into one step; an element after a modifier starts the next
 *       one, which goes off where the step before it ended.</li>
 *   <li>Projectile and Radius are shapes. The first in a step names its form; Projectile then Radius is a bolt that
 *       explodes, Radius then Projectile a ring of bolts.</li>
 *   <li>Duration and Power before the first shape (or with no shape) change the cast: held, harder. After a shape they
 *       change the nearest shape on their left: Projectile flies further / punches through, Radius stays / throws
 *       back (Kinetic: pulls in). A ring is all bolts, so there they always act on the bolts.</li>
 * </ul>
 * Pure.
 */
public final class SpellGrammar {

    private SpellGrammar() {
    }

    /** The steps of {@code pattern}, in the order they go off; at least one. */
    public static List<SpellStep> parse(SpellPattern pattern) {
        List<SpellStep> steps = new ArrayList<>();
        List<RuneType> elements = new ArrayList<>();
        List<RuneType> modifiers = new ArrayList<>();
        for (RuneType rune : pattern.runes()) {
            if (rune.isElement()) {
                if (!modifiers.isEmpty()) {
                    steps.add(step(elements, modifiers));
                    elements.clear();
                    modifiers.clear();
                }
                if (!elements.contains(rune)) elements.add(rune);
            } else {
                modifiers.add(rune);
            }
        }
        steps.add(step(elements, modifiers));
        return List.copyOf(steps);
    }

    /**
     * Whether every step of {@code pattern} is an area, so it can be cast without a free arm: the only
     * spells a player held in talons may cast. The client and the server both ask here.
     */
    public static boolean isAreaSpell(SpellPattern pattern) {
        return parse(pattern).stream().allMatch(step -> step.form().isArea());
    }

    private static SpellStep step(List<RuneType> elements, List<RuneType> modifiers) {
        int bolts = 0, radius = 0, hold = 0, range = 0, linger = 0, power = 0, pierce = 0, force = 0;
        RuneType first = null; // the shape that names the form
        for (RuneType m : modifiers) {
            if (m == RuneType.PROJECTILE || m == RuneType.RADIUS) {
                first = m;
                break;
            }
        }
        boolean ring = first == RuneType.RADIUS && modifiers.contains(RuneType.PROJECTILE);
        RuneType shape = null; // the nearest shape on the left
        for (RuneType m : modifiers) {
            switch (m) {
                case PROJECTILE -> {
                    bolts++;
                    shape = m;
                }
                case RADIUS -> {
                    radius++;
                    shape = m;
                }
                case DURATION -> {
                    if (shape == null) hold++;
                    else if (ring || shape == RuneType.PROJECTILE) range++;
                    else linger++;
                }
                case POWER -> {
                    if (shape == null) power++;
                    else if (ring || shape == RuneType.PROJECTILE) pierce++;
                    else force++;
                }
                default -> throw new IllegalStateException("Not a modifier: " + m);
            }
        }
        SpellStep.Form form = ring ? SpellStep.Form.RING
                : first == RuneType.PROJECTILE ? SpellStep.Form.BOLT
                : first == RuneType.RADIUS ? SpellStep.Form.BLAST
                : hold > 0 ? SpellStep.Form.STREAM : SpellStep.Form.BURST;
        return new SpellStep(elements, form, bolts, radius, hold, range, linger, power, pierce, force);
    }
}
