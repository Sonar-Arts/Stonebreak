package com.stonebreak.mobs.vulture;

import com.stonebreak.mobs.entities.LivingEntity;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** What a bird spawned by command has for a nest: the spot it appeared on. Nobody can break it. */
record MakeshiftHome(Vector3dc spot) implements VultureHome {

    private static final double FLOOR_SLACK = 0.5;
    private static final double HEIGHT = 2.0;

    @Override
    public Vector3d perch() {
        return new Vector3d(spot);
    }

    @Override
    public boolean stands() {
        return true;
    }

    @Override
    public boolean contains(Vector3dc feet) {
        double dy = feet.y() - spot.y();
        return Math.hypot(feet.x() - spot.x(), feet.z() - spot.z()) <= VultureTuning.MAKESHIFT_NEST_RADIUS
                && dy >= -FLOOR_SLACK && dy <= HEIGHT;
    }

    @Override
    public void birdDied(LivingEntity bird) {
        // Nobody is keeping count.
    }
}
