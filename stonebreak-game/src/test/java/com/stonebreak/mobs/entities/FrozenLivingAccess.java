package com.stonebreak.mobs.entities;

import com.openmason.engine.physics.PhysicsWorld;

/** What the frozen classes of entities need of this package. */
public final class FrozenLivingAccess {

    private FrozenLivingAccess() {
    }

    public static long originX(PhysicsWorld physics) { return PhysicsFrame.originX(physics); }
    public static long originY(PhysicsWorld physics) { return PhysicsFrame.originY(physics); }
    public static long originZ(PhysicsWorld physics) { return PhysicsFrame.originZ(physics); }
}
