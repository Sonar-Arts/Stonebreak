package com.stonebreak.mobs.entities.runes;

import com.stonebreak.mobs.entities.LivingEntity;

/** What a rune element does to a creature it hits, on top of the hit's damage. */
@FunctionalInterface
public interface ElementEffect {

    /** Nothing on top of the damage: Kinetic, whose identity is the hit itself, and whatever is no element. */
    ElementEffect NONE = (target, damage, hit) -> { };

    /**
     * @param target the creature hit (already damaged)
     * @param damage the average of the hit's dice, which effects may scale from
     * @param hit    who cast it, where it came from and who else is near
     */
    void apply(LivingEntity target, float damage, RuneHit hit);
}
