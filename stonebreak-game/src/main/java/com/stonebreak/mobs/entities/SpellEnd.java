package com.stonebreak.mobs.entities;

import org.joml.Vector3d;
import org.joml.Vector3fc;

/** Told where a bolt or an area of a runic spell ended, so the spell's next step can go off there. */
@FunctionalInterface
public interface SpellEnd {

    /** The last step of a spell: nothing follows. */
    SpellEnd NOTHING = (at, direction) -> { };

    /**
     * @param at        where it ended
     * @param direction the way it was going, or null for an area
     */
    void at(Vector3d at, Vector3fc direction);
}
