package com.stonebreak.mobs.vulture;

import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * The nest a vulture or a chick belongs to, as the birds need it. The nest's registry
 * ({@code mobs.vulture.nest}) hands it to them; a bird spawned by command has none.
 */
public interface VultureHome {

    /** Where a bird stands in the middle of the nest: its feet, on top of the block. A fresh vector. */
    Vector3d perch();

    /** Whether the nest is still there. A vulture whose nest is gone leaves for good. */
    boolean stands();

    /** Whether {@code feet} are in the nest: over its nine blocks, from its floor to about two blocks up. */
    boolean contains(Vector3dc feet);

    /** {@code bird} died; called once. */
    void birdDied(com.stonebreak.mobs.entities.LivingEntity bird);

    /** Player {@code playerId} hurt or killed a chick of this nest: its adult, if any, hears it cry. */
    default void chickHurt(int playerId) {
    }
}
