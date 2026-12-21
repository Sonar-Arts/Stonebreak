package com.stonebreak.player.combat.magic.runes;

import java.util.List;

/**
 * One step of a runic spell resolved into numbers: what it does in the world. Built by {@link RuneEffectCompiler}.
 *
 * @param elements    the elements it strikes with; the hit's damage is shared between their effects
 * @param form        its shape
 * @param damage      average of the dice each hit rolls (one bolt's, the blast's, one stream sweep's), see
 *                    {@link com.stonebreak.gameplay.DamageDice#near}; Kinetic's roll is scaled by distance when it lands
 * @param bolts       bolts in one volley; 0 when it does not fly
 * @param range       how far each bolt flies, blocks
 * @param pierce      enemies each bolt punches through before it lands
 * @param radius      area of the hit; 0 means a single target
 * @param linger      seconds an area stays by itself after the hit (after the release, when held)
 * @param pulseDamage average of the dice each pulse rolls while an area stays or is held
 * @param interval    seconds between an area's pulses, or between a held step's volleys or sweeps
 * @param held        whether it lasts while the cast key is down
 * @param knockback   push away from the centre of the area (Kinetic: toward it); 0 = none
 * @param intModifier the caster's INT modifier: added to every roll but a pulse's, and to what a saving throw must reach
 */
public record RuneEffect(List<RuneType> elements, SpellStep.Form form, float damage, int bolts, float range, int pierce,
                         float radius, float linger, float pulseDamage, float interval, boolean held,
                         float knockback, int intModifier) {

    public RuneEffect {
        elements = List.copyOf(elements);
    }

    /** A plain single-target bolt (a cantrip's). */
    public static RuneEffect bolt(RuneType element, float damage, float range, int intModifier) {
        return new RuneEffect(List.of(element), SpellStep.Form.BOLT, damage, 1, range, 0, 0f, 0f, 0f, 1f, false, 0f,
                intModifier);
    }

    /** The leading element: the one that names its look where only one can show. */
    public RuneType element() {
        return elements.get(0);
    }

    public boolean isBolt() {
        return form == SpellStep.Form.BOLT;
    }

    /** Whether its area pulses on by itself for a while. */
    public boolean leavesZone() {
        return linger > 0f;
    }

    /** True for a held area: the one kind of step its caster steers. */
    public boolean heldArea() {
        return held && form == SpellStep.Form.BLAST;
    }
}
