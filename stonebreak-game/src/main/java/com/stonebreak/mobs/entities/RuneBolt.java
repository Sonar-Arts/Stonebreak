package com.stonebreak.mobs.entities;

import static com.stonebreak.player.PlayerConstants.RUNE_PROJECTILE_SPEED;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.fx.TrailFx;
import com.stonebreak.mobs.entities.runes.RuneSpellFx;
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
 *
 * <p>Looks: the element's {@link RuneSpellFx} cast flash where it leaves, its trail in flight and its burst where
 * it lands, sized by the spell's radius and strength. Drawn copies only (client shadows): after landing the bolt
 * lingers {@link #IMPACT_LINGER} seconds so the impact state and final position reach every client.
 */
public class RuneBolt extends Entity {

    private static final float MAX_AGE = 5.0f;
    private static final float HIT_RADIUS = 0.5f;
    // Sub-steps so a fast bolt cannot tunnel through thin blocks or skip creatures (as FireBolt).
    private static final float COLLISION_STEP = 0.25f;
    /** How long a landed bolt stays, so clients see it land where it did (as FireBolt). */
    static final float IMPACT_LINGER = 0.25f;
    /** Replicated (EntityAnimS2C) when the bolt lands, so a client shadow bursts and hides its core. */
    static final String IMPACT_STATE = "Impact";

    private final Vector3f direction;
    private final RuneType element;
    private final float damage;
    private final float range;
    private final float radius;
    private final float zoneDuration;
    private final float pulseDamage;
    private float distanceTraveled;
    private boolean impacted;
    private float impactAge;

    // Client shadow visuals (see updateClientVisuals).
    private final TrailFx trail;
    private final Vector3d lastShadowPos = new Vector3d(Double.NaN, 0, 0);
    private boolean castShown;
    /**
     * The cast flash waits until the bolt is this far from the viewer's eye: a bolt leaves its caster's hand a hand's
     * width from the eye, where the flash would white out the caster's own view. Others see it where it left.
     */
    static final double CAST_FLASH_MIN_VIEW_DIST = 1.5;
    /** Seconds the cast flash waits at the most (a bolt that lands at point blank still flashes). */
    static final float CAST_FLASH_MAX_WAIT = 0.25f;
    private float castWait;
    private boolean burstShown;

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
        this.trail = new TrailFx(RuneSpellFx.id(element, RuneSpellFx.Kind.TRAIL));
    }

    /**
     * A client's copy of a bolt, from what the spawn replicates: its element, area radius (0 = single target) and
     * visual {@code intensity} (see {@link RuneSpellFx#intensity}). Shadows never simulate, so only these matter.
     */
    public static RuneBolt shadow(World world, Vector3dc position, RuneType element, float radius, float intensity) {
        return new RuneBolt(world, position, new Vector3f(0, 0, 1), element,
                intensity * com.stonebreak.player.PlayerConstants.RUNE_BASE_DAMAGE, 0f, radius, 0f, 0f);
    }

    @Override
    public void update(float deltaTime) {
        age += deltaTime;
        velocity.set(0, 0, 0);
        onGround = false;
        if (impacted) {
            impactAge += deltaTime;
            if (impactAge >= IMPACT_LINGER) {
                alive = false;
            }
            return;
        }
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
            if (block != null && block != BlockType.AIR && !block.passesProjectiles()) { // cuts through grass and flowers
                land(null);
                return;
            }
            // A Glint orb of light on the path goes out; the bolt flies on through it.
            LightOrb.shatterAlong(em, position, next, 0f, getOwnerPlayerId());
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
        impacted = true;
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

    /** Area radius of the hit; 0 for a single-target bolt. */
    public float getRadius() { return radius; }

    /** The hit's strength for its visuals, see {@link RuneSpellFx#intensity}. */
    public float getVisualIntensity() { return RuneSpellFx.intensity(damage); }

    /** True while the bolt is within {@link #CAST_FLASH_MIN_VIEW_DIST} of the viewer's eye. */
    private boolean nearViewer() {
        com.stonebreak.player.Player viewer = com.stonebreak.core.Game.getPlayer();
        if (viewer == null || viewer.getCamera() == null) return false;
        return viewer.getCamera().getPosition().distanceSquared(position)
                < CAST_FLASH_MIN_VIEW_DIST * CAST_FLASH_MIN_VIEW_DIST;
    }

    /** Whether the bolt has landed and is only lingering (its core is no longer drawn). */
    public boolean isImpacted() { return impacted; }

    /**
     * Client shadow: the cast flash on the first frame (where the bolt left the caster), then the trail behind its
     * interpolated motion until it lands.
     */
    @Override
    public void updateClientVisuals(float deltaTime) {
        if (!castShown && (impacted || (castWait += deltaTime) >= CAST_FLASH_MAX_WAIT || !nearViewer())) {
            castShown = true;
            RuneSpellFx.cast(element, position.x, position.y, position.z, getVisualIntensity());
        }
        if (impacted) {
            return;
        }
        if (!Double.isNaN(lastShadowPos.x)) {
            float bx = (float) (lastShadowPos.x - position.x);
            float by = (float) (lastShadowPos.y - position.y);
            float bz = (float) (lastShadowPos.z - position.z);
            float len = (float) Math.sqrt(bx * bx + by * by + bz * bz);
            if (len > 1e-3f) {
                trail.follow(position.x, position.y, position.z, bx / len, by / len, bz / len);
            }
        }
        lastShadowPos.set(position);
    }

    @Override
    public void applyNetworkState(String state) {
        if (IMPACT_STATE.equals(state)) {
            impacted = true;
            showBurst();
        }
    }

    @Override
    public String networkVisualState() {
        return impacted ? IMPACT_STATE : null;
    }

    /** The trail stops and the element bursts where the bolt is, once. */
    private void showBurst() {
        if (burstShown) return;
        burstShown = true;
        trail.end();
        RuneSpellFx.burst(element, position.x, position.y, position.z, radius, getVisualIntensity());
    }

    @Override
    public void onRemovedFromWorld() {
        trail.end();
        // A shadow the server dropped before its impact state arrived still bursts where it was last seen.
        if (isNetworkShadow() && (castShown || castWait > 0f)) { // its visuals ran at least once
            showBurst();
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
    public void render(Renderer renderer) {
        // Drawn by the entity renderer (GlowCubeRenderer).
    }

    @Override
    public EntityType getType() {
        return EntityType.RUNE_BOLT;
    }
}
