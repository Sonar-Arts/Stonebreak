package com.stonebreak.mobs.vulture;

import com.stonebreak.mobs.entities.EntityType;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** Prey that is wherever a test puts it. */
final class FakePrey implements Prey {

    private final EntityType kind;
    private final Vector3d feet;

    FakePrey() {
        this(EntityType.SHEEP, 0, 0, 0);
    }

    FakePrey(EntityType kind, double x, double y, double z) {
        this.kind = kind;
        this.feet = new Vector3d(x, y, z);
    }

    @Override
    public EntityType kind() {
        return kind;
    }

    @Override
    public Vector3d feet(Vector3d out) {
        return out.set(feet);
    }

    @Override
    public float height() {
        return 1f;
    }

    @Override
    public boolean seizable() {
        return true;
    }

    @Override
    public boolean visibleFrom(Vector3dc eye) {
        return true;
    }

    @Override
    public boolean saves(int dc) {
        return false;
    }

    @Override
    public void strike(float amount, Vector3dc from) {
    }

    @Override
    public void peck(float amount, Vector3dc from) {
    }

    @Override
    public boolean seize(DireVulture vulture) {
        return false;
    }
}
