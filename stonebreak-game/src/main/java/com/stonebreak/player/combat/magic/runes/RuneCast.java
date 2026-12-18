package com.stonebreak.player.combat.magic.runes;

import com.stonebreak.player.combat.magic.SpellCast;

/**
 * One cast of a spell slot. A held spell sends the same cast again for each volley or sweep.
 *
 * @param id      tells this cast from the caster's others (the key held down belongs to one of them)
 * @param pattern the spelling
 * @param mods    Resonance's modifiers when it was cast
 * @param plan    what the spelling does, compiled for the caster
 */
public record RuneCast(int id, SpellPattern pattern, SpellCast mods, SpellPlan plan) {

    public static RuneCast of(int id, SpellPattern pattern, SpellCast mods, int intelligence) {
        return new RuneCast(id, pattern, mods, RuneEffectCompiler.compile(pattern, mods, intelligence));
    }
}
