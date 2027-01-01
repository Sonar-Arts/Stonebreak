package com.stonebreak.frozen.things;

import com.stonebreak.mobs.entities.*;

import static com.stonebreak.player.PlayerConstants.CALTROP_CONTACT_RADIUS;
import static com.stonebreak.player.PlayerConstants.FLAT_FOOTED_DURATION;

import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

/**
 * A caltrop cluster spawned by the Rogue's Caltrop Scatter. Rests on the ground for its duration and
 * flat-foots the first creature to step on it, then is consumed. The Rogue is immune by construction:
 * caltrops only test living entities (mobs), and the player is not one of them.
 *
 * <p>Detached from the caster and dumb, in the spirit of {@link FrozenRuneZone}: it owns only its
 * lifetime and the single contact check.</p>
 */
public class FrozenCaltropCluster extends FrozenEntity {

    private final float duration;

    public FrozenCaltropCluster(World world, Vector3dc position, float duration) {
        super(world, position);
        this.duration = duration;
        this.width = 0.4f;
        this.height = 0.25f;
        this.length = 0.4f;
        // Small, low spiky footprint for the glow-cube render path.
        this.scale.set(0.4f, 0.25f, 0.4f);
    }

    @Override
    public void update(float deltaTime) {
        age += deltaTime;

        // Stationary: keep velocity zeroed so FrozenEntityManager's physics step is a no-op.
        velocity.set(0, 0, 0);
        onGround = true;

        if (age > duration) {
            alive = false;
            return;
        }

        FrozenEntityManager entityManager = FrozenEntityManager.of(world); // server-spawned: scan the OWNING world
        if (entityManager == null) return;

        for (LivingEntity entity : entityManager.getLivingEntities()) {
            if (!entity.isAlive()) continue;
            if (entity.getPosition().distance(position) > CALTROP_CONTACT_RADIUS) continue;

            entity.applyStatusEffect(StatusEffectType.FLAT_FOOTED, FLAT_FOOTED_DURATION, 0f);
            alive = false; // cluster is consumed on contact
            return;
        }
    }

    @Override
    public boolean isSelfPropelled() {
        return true;
    }

    @Override
    public boolean isPersistent() {
        return false;
    }

    @Override
    public EntityType getType() {
        return EntityType.CALTROP_CLUSTER;
    }
}
