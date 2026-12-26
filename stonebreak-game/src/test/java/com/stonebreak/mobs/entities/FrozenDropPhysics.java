package com.stonebreak.mobs.entities;

import com.stonebreak.util.DropSpawnResolver;
import com.stonebreak.world.World;
import com.stonebreak.world.physics.WorldPhysics;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * The drops' tick as it was before they became engine bodies (issue #442): integrate, then resolve
 * ({@code DropWorldCollision.resolveGround} and the drops' {@code applyDropPhysics}, commit 2dabcaf3b),
 * without water. The reference of {@link DropPhysicsParityTest}; never edit.
 */
final class FrozenDropPhysics {
    private static final float SIZE = 0.25f;
    private static final float GROUND_PROBE_BIAS = 0.01f;

    final World world;
    final Vector3d position;
    final Vector3f velocity;
    boolean onGround;

    FrozenDropPhysics(World world, Vector3d position, Vector3f velocity) {
        this.world = world;
        this.position = new Vector3d(position);
        this.velocity = new Vector3f(velocity);
    }

    void tick(float dt) {
        if (!onGround) velocity.y -= 12.0f * dt;
        velocity.mul(0.995f);
        Vector3d old = new Vector3d(position);
        position.fma(dt, velocity);
        resolve(old);
        if (onGround) {
            velocity.x *= 0.9f;
            velocity.z *= 0.9f;
            if (Math.abs(velocity.x) < 0.005f) velocity.x = 0;
            if (Math.abs(velocity.z) < 0.005f) velocity.z = 0;
        }
    }

    private void resolve(Vector3d old) {
        long x = (long) Math.floor(position.x), y = (long) Math.floor(position.y), z = (long) Math.floor(position.z);
        if (DropSpawnResolver.isEmbedded(world, x, y, z)) {
            float surface = surface(x, y, z);
            if (surface > 0f && (old.y >= y + surface || surface < 1.0f)) {
                ground(y + surface + SIZE / 2.0);
                return;
            }
            Vector3d escape = DropSpawnResolver.resolveEscape(world, x, y, z, old);
            if (escape != null) {
                position.set(escape);
                velocity.zero();
            }
            onGround = false;
            return;
        }
        long probeY = (long) Math.floor(position.y - SIZE / 2 - GROUND_PROBE_BIAS);
        float surface = surface(x, probeY, z);
        if (surface > 0f) {
            ground(probeY + surface + SIZE / 2.0);
        } else {
            onGround = false;
        }
    }

    private void ground(double restY) {
        position.y = restY;
        onGround = true;
        if (velocity.y < 0) {
            velocity.y = -velocity.y * 0.4f;
            if (Math.abs(velocity.y) < 0.2f) velocity.y = 0;
        }
    }

    private float surface(long x, long y, long z) {
        float h = SIZE / 2f;
        return WorldPhysics.of(world).cellTop(x, y, z, position.x - h, position.z - h, position.x + h, position.z + h,
            WorldPhysics.DROP_MASK);
    }
}
