package com.stonebreak.mobs.entities.runes;

import com.stonebreak.mobs.entities.LivingEntity;

/** What a rune element does to a creature it hits, on top of the hit's damage. */
@FunctionalInterface
public interface ElementEffect {

    /** Plain damage: elements whose effect is not authored yet. */
    ElementEffect NONE = (target, damage, creditPlayerId) -> { };

    /**
     * @param target the creature hit (already damaged)
     * @param damage the hit's damage, which effects may scale from
     * @param creditPlayerId the caster, credited with any damage over time (negative: nobody)
     */
    void apply(LivingEntity target, float damage, int creditPlayerId);
}
