package com.stonebreak.mobs.entities;

import com.stonebreak.gameplay.DamageDice;
import com.stonebreak.items.weapon.CombatRolls;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.rendering.Renderer;
import com.stonebreak.fx.Fx;
import com.stonebreak.fx.TrailFx;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

/**
 * Projectile entity fired from the player when right-clicking with a Staff.
 * Travels in a straight line, damages living entities on contact, and
 * despawns on block collision or after its TTL expires.
 */
public class FireBolt extends Entity {

    private static final float BOLT_SPEED = 25.0f;
    /** Sub-step of a bolt that flies through some blocks ({@link #flyThrough}). */
    private static final float COLLISION_STEP = 0.25f;
    private static final float MAX_AGE    = 5.0f;
    private static final DamageDice DAMAGE = DamageDice.parse("2d6+1");
    // Body boxes are grown by the bolt's half-size when it sweeps through them.
    private static final float HIT_MARGIN = 0.15f;
    /** How long an impacted bolt stays: the longest trail/burst particle's life. */
    private static final float IMPACT_LINGER = 0.75f;
    /** Flames streaming back from a flying bolt (Stonebreak#441; follows the bolt, launched along its back). */
    public static final String TRAIL_FX = "stonebreak:fire_trail";
    /** The burst of flame where the bolt strikes. */
    public static final String IMPACT_FX = "stonebreak:fire_burst";
    /** Replicated (EntityAnimS2C) when the bolt hits, so a client shadow bursts and hides its core. */
    static final String IMPACT_STATE = "Impact";

    /** Unit travel direction; a homing subclass turns it in {@link #steer}. */
    protected final Vector3f direction;
    private final com.openmason.engine.physics.RayHit rayHit = new com.openmason.engine.physics.RayHit();
    // Once true the bolt has hit something and stops moving; it stays alive only
    // long enough for its trail/impact particles to fade out before despawning.
    private boolean impacted = false;
    private float impactAge;
    /** Drawn copies only (see {@link #drawsParticles}): the server world's bolt is never rendered. */
    private final TrailFx trail = new TrailFx(TRAIL_FX);
    /** Shadow only: last interpolated position, to aim the trail behind its motion. */
    private final Vector3d lastShadowPos = new Vector3d(Double.NaN, 0, 0);
    /**
     * Which way the bolt is seen to fly, for the fireball's tail. A client shadow is built
     * with a placeholder direction, so it has no heading until it has been seen to move.
     */
    private final Vector3f heading = new Vector3f();
    private boolean hasHeading;

    public FireBolt(World world, Vector3dc position, Vector3f direction) {
        super(world, position);
        this.direction = new Vector3f(direction).normalize();
        this.width  = 0.3f;
        this.height = 0.3f;
        this.length = 0.3f;
        // Face the travel direction
        this.rotation.y = com.openmason.engine.model.ModelFacing.yawToward(this.direction.x, this.direction.z);
        // Scale the visual cube to match bounding box
        this.scale.set(0.3f, 0.3f, 0.3f);
    }

    @Override
    public void update(float deltaTime) {
        age += deltaTime;

        // Keep velocity zeroed so EntityManager's physics step is a no-op
        velocity.set(0, 0, 0);
        onGround = false;

        // After impact the bolt no longer moves — it stays long enough for the trail and burst
        // to fade (on clients too: their shadow goes when this does), then despawns.
        if (impacted) {
            impactAge += deltaTime;
            if (impactAge >= IMPACT_LINGER || age > maxAge() + 2.0f) {
                alive = false;
            }
            return;
        }

        if (age > maxAge()) {
            impact();
            return;
        }

        steer(deltaTime);
        float travel = speed() * deltaTime;
        heading.set(direction);
        hasHeading = true;

        // One swept move per update (OpenMason #117): the bolt's box against every block shape,
        // door and model in its path, and the centre line against water — no frame rate lets a fast
        // bolt tunnel through a thin block or skip past a mob.
        Vector3d end = new Vector3d(position).fma(travel, direction);
        float reach = 1.0f; // fraction of the move before the first block or water
        boolean hitBlock = false;
        long hitX = 0, hitY = 0, hitZ = 0;
        if (world != null && travel > 0.0f) {
            com.stonebreak.world.physics.WorldPhysics physics = com.stonebreak.world.physics.WorldPhysics.of(world);
            if (physics.sweep(position.x, position.y, position.z, end.x, end.y, end.z,
                    HIT_MARGIN, HIT_MARGIN, HIT_MARGIN, com.stonebreak.world.physics.WorldPhysics.PROJECTILE_MASK, rayHit)) {
                reach = (float) rayHit.distance;
                hitBlock = true;
                hitX = rayHit.x;
                hitY = rayHit.y;
                hitZ = rayHit.z;
            }
            if (physics.raycast(position.x, position.y, position.z, direction.x, direction.y, direction.z, travel,
                    0, com.stonebreak.world.physics.WorldPhysics.WATER, rayHit)
                    && rayHit.distance / travel < reach) {
                reach = (float) (rayHit.distance / travel);
                hitBlock = false; // water first
            }
        }
        if (hitBlock && passesThrough(world.getBlockAt(hitX, hitY, hitZ))) {
            // The first thing in the way is something this bolt flies on through (a wisp through
            // leaves): sample its way along the rest of this tick's travel instead.
            if (flyThrough(travel)) {
                return;
            }
        } else {
            Vector3d stop = new Vector3d(position).fma(travel * reach, direction);
            // Entity collision — whatever is on the stretch it actually flew.
            putOutLights(position, stop);
            boolean struck = strike(position, stop);
            position.set(stop);
            if (struck || reach < 1.0f) {
                impact();
                return;
            }
        }

        // The fire trail follows the bolt — only where it is drawn: the server world's copy is
        // never rendered (clients trail their shadow instead).
        if (drawsParticles()) {
            trail.follow(position.x, position.y, position.z, -direction.x, -direction.y, -direction.z);
        }
    }

    /**
     * Advances {@code travel} in {@link #COLLISION_STEP} sub-steps, sampling the block at each
     * leading point: for a bolt that flies through some blocks ({@link #passesThrough}), which a
     * single sweep cannot express. Returns whether the bolt hit something and is spent.
     */
    private boolean flyThrough(float travel) {
        float remaining = travel;
        while (remaining > 0.0f && !impacted) {
            float stepLen = Math.min(COLLISION_STEP, remaining);
            remaining -= stepLen;
            Vector3d newPos = new Vector3d(position).fma(stepLen, direction);
            BlockType block = world.getBlockAt(
                    (long) Math.floor(newPos.x),
                    (long) Math.floor(newPos.y),
                    (long) Math.floor(newPos.z));
            if (block != null && !passesThrough(block)) {
                impact();
                return true;
            }
            putOutLights(position, newPos);
            boolean struck = strike(position, newPos);
            position.set(newPos);
            if (struck) {
                impact();
                return true;
            }
        }
        return false;
    }

    /** Flight speed, blocks per second. */
    protected float speed() {
        return BOLT_SPEED;
    }

    /** Seconds of flight before the bolt fizzles out. */
    protected float maxAge() {
        return MAX_AGE;
    }

    /** Turns {@link #direction} before this tick's move; the staff's bolt flies straight. */
    protected void steer(float deltaTime) {
    }

    /** Whether the bolt flies on through {@code block} rather than bursting on it: air and tall grass, flowers, saplings. */
    protected boolean passesThrough(BlockType block) {
        return block == BlockType.AIR || block.passesProjectiles();
    }

    /** Puts out any Glint orb of light on the stretch {@code from → to} (it flies on through). */
    private void putOutLights(Vector3dc from, Vector3dc to) {
        LightOrb.shatterAlong(OwningEntityManager.of(this), from, to, HIT_MARGIN, getOwnerPlayerId());
    }

    /**
     * Hits whatever is on the segment {@code from}→{@code to}, if anything: the staff's bolt burns
     * the first living entity on it.
     *
     * @return whether something was hit (the bolt is spent)
     */
    protected boolean strike(Vector3dc from, Vector3dc to) {
        EntityManager em = OwningEntityManager.of(this); // server-spawned: scan the OWNING world
        LivingEntity hit = em != null ? ProjectileSweep.firstHit(em, from, to, HIT_MARGIN) : null;
        if (hit == null) {
            return false;
        }
        ProjectileDamage.deal(this, hit, CombatRolls.attack(DAMAGE), LivingEntity.DamageSource.FIRE);
        return true;
    }

    /** What colour the ball and its trail burn. */
    public Palette palette() {
        return Palette.FIRE;
    }

    /**
     * A fireball's colours, hottest last: {@code rim} at the flickering edge through {@code body}
     * and {@code mid} to the {@code core}; {@code halo} is the glow around it and {@code trail} its
     * particles (RGB).
     */
    public record Palette(Vector3f rim, Vector3f body, Vector3f mid, Vector3f core, Vector3f halo,
                          Vector3f trail) {
        public static final Palette FIRE = new Palette(
                new Vector3f(0.55f, 0.04f, 0.0f), new Vector3f(1.0f, 0.36f, 0.02f),
                new Vector3f(1.0f, 0.78f, 0.22f), new Vector3f(1.0f, 0.97f, 0.86f),
                new Vector3f(1.0f, 0.42f, 0.08f), new Vector3f(1.0f, 0.35f, 0.0f));
        /** Will-o'-wisp fire: cold blue, white at the heart. */
        public static final Palette VESTIGE = new Palette(
                new Vector3f(0.02f, 0.10f, 0.45f), new Vector3f(0.10f, 0.42f, 1.0f),
                new Vector3f(0.45f, 0.78f, 1.0f), new Vector3f(0.88f, 0.96f, 1.0f),
                new Vector3f(0.20f, 0.50f, 1.0f), new Vector3f(0.25f, 0.55f, 1.0f));
    }

    private boolean drawsParticles() {
        return world == null || world.isRenderOnly() || world.isScene();
    }

    /**
     * Client shadow: the server's bolt makes no particles for us, so trail behind the
     * interpolated motion here, and burst when the impact state arrives.
     */
    @Override
    public void updateClientVisuals(float deltaTime) {
        if (!impacted && !Double.isNaN(lastShadowPos.x)) {
            float bx = (float) (lastShadowPos.x - position.x);
            float by = (float) (lastShadowPos.y - position.y);
            float bz = (float) (lastShadowPos.z - position.z);
            float len = (float) Math.sqrt(bx * bx + by * by + bz * bz);
            if (len > 1e-3f) {
                heading.set(-bx / len, -by / len, -bz / len);
                hasHeading = true;
                trail.follow(position.x, position.y, position.z, bx / len, by / len, bz / len);
            }
        }
        lastShadowPos.set(position);
    }

    @Override
    public void applyNetworkState(String state) {
        if (IMPACT_STATE.equals(state)) {
            impact();
        }
    }

    @Override
    public String networkVisualState() {
        return impacted ? IMPACT_STATE : null;
    }

    /**
     * Stops the bolt: the trail stops emitting and a burst of flame goes up where it struck. The
     * entity lingers while the trail's last flames fade (its core is no longer drawn), so a client's
     * shadow does not vanish before the impact state reaches it.
     */
    private void impact() {
        if (impacted) return;
        impacted = true;
        if (drawsParticles()) {
            trail.end();
            Fx.fire(IMPACT_FX, position.x, position.y, position.z);
        }
    }

    @Override
    public void onRemovedFromWorld() {
        trail.end();
    }

    /** Whether the bolt has been seen to move, so {@link #getHeading} is meaningful. */
    public boolean hasHeading() {
        return hasHeading;
    }

    /** Unit direction the bolt is seen to fly in, copied into {@code dest}. */
    public Vector3f getHeading(Vector3f dest) {
        return dest.set(heading);
    }

    /** Whether the bolt has struck something and is now just fading out. */
    public boolean isImpacted() {
        return impacted;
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
        // Rendering is handled externally by EntityRenderer
    }

    @Override
    public EntityType getType() {
        return EntityType.FIRE_BOLT;
    }
}
