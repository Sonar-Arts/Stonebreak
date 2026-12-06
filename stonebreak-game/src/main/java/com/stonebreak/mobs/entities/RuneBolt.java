package com.stonebreak.mobs.entities;

import static com.stonebreak.player.PlayerConstants.RUNE_PROJECTILE_SPEED;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.rendering.Renderer;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

/**
 * A runic spell with Projectile runes: an aimed bolt that flies up to {@code range} and lands on
 * the first creature or block it meets, or where its range runs out. Landing strikes the creature
 * hit (no Radius) or everything within {@code radius}; with Duration runes it leaves a
 * {@link RuneZone} there. All numbers are precomputed by the cast.
 */
public class RuneBolt extends Entity {

    private static final float MAX_AGE = 5.0f;
    private static final float HIT_RADIUS = 0.5f;
    // Sub-steps so a fast bolt cannot tunnel through thin blocks or skip creatures (as FireBolt).
    private static final float COLLISION_STEP = 0.25f;

    private final Vector3f direction;
    private final RuneType element;
    private final float damage;
    private final float range;
    private final float radius;
    private final float zoneDuration;
    private final float pulseDamage;
    private float distanceTraveled;

    public RuneBolt(World world, Vector3dc position, Vector3f direction, RuneType element, float damage,
                    float range, float radius, float zoneDuration, float pulseDamage) {
        super(world, position);
        this.direction = new Vector3f(direction).normalize();
        this.element = element;
        this.damage = damage;
        this.range = range;
        this.radius = radius;
        this.zoneDuration = zoneDuration;
        this.pulseDamage = pulseDamage;
        this.width = 0.25f;
        this.height = 0.25f;
        this.length = 0.25f;
        this.rotation.y = com.openmason.engine.model.ModelFacing.yawToward(this.direction.x, this.direction.z);
        this.scale.set(0.25f, 0.25f, 0.25f);
    }

    @Override
    public void update(float deltaTime) {
        age += deltaTime;
        velocity.set(0, 0, 0);
        onGround = false;
        if (age > MAX_AGE) {
            land(null);
            return;
        }

        float remaining = RUNE_PROJECTILE_SPEED * deltaTime;
        EntityManager em = OwningEntityManager.of(this); // server-spawned: scan the OWNING world
        while (remaining > 0.0f && alive) {
            float stepLen = Math.min(COLLISION_STEP, remaining);
            remaining -= stepLen;
            Vector3d next = new Vector3d(position).fma(stepLen, direction);
            BlockType block = world.getBlockAt(
                    (int) Math.floor(next.x), (int) Math.floor(next.y), (int) Math.floor(next.z));
            if (block != null && block != BlockType.AIR) {
                land(null);
                return;
            }
            position.set(next);
            distanceTraveled += stepLen;
            if (distanceTraveled >= range) {
                land(null);
                return;
            }
            if (em == null) continue;
            for (Entity e : em.getEntitiesInRange(position, HIT_RADIUS)) {
                if (e instanceof LivingEntity le && le.isAlive() && le.isPlayerAttackable()) {
                    land(le);
                    return;
                }
            }
        }
    }

    /** Ends the flight here, striking {@code target} (or the area) and leaving a zone if the spell has one. */
    private void land(LivingEntity target) {
        alive = false;
        EntityManager em = OwningEntityManager.of(this);
        if (radius > 0f) {
            RuneStrike.area(this, em, position, radius, element, damage, null);
        } else {
            RuneStrike.hit(this, target, element, damage);
        }
        if (zoneDuration > 0f && em != null) {
            RuneZone zone = em.spawnRuneZone(position, element, Math.max(radius,
                    com.stonebreak.player.PlayerConstants.RUNE_ZONE_MIN_RADIUS), 0f, pulseDamage, zoneDuration);
            zone.setOwnerPlayerId(getOwnerPlayerId());
        }
    }

    public RuneType getElement() { return element; }

    @Override
    public boolean isSelfPropelled() {
        return true;
    }

    @Override
    public boolean isPersistent() {
        return false;
    }

    @Override
    public void render(Renderer renderer) {
        // Drawn by the entity renderer (GlowCubeRenderer).
    }

    @Override
    public EntityType getType() {
        return EntityType.RUNE_BOLT;
    }
}
