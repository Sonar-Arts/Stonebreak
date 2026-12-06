package com.stonebreak.mobs.entities;

import static com.stonebreak.player.PlayerConstants.RUNE_ZONE_PULSE_INTERVAL;

import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.rendering.Renderer;
import com.stonebreak.world.World;
import org.joml.Vector3dc;

/**
 * Where a runic spell lands as an area: a self-burst around the caster, a bolt's blast, or a
 * lingering zone (Duration runes). It strikes everything inside once on arrival with
 * {@code hitDamage} (skipped when 0, e.g. a bolt already struck), then, for {@code duration}
 * seconds, pulses {@code pulseDamage} every {@link com.stonebreak.player.PlayerConstants#RUNE_ZONE_PULSE_INTERVAL}.
 * All numbers are precomputed by the cast; the zone stays dumb.
 */
public class RuneZone extends Entity {

    /** How long a zone without Duration stays visible after its one strike, in seconds. */
    static final float FLASH_SECONDS = 0.35f;

    private final RuneType element;
    private final float radius;
    private final float hitDamage;
    private final float pulseDamage;
    private final float duration;
    private boolean struck;
    private float pulseTimer;

    public RuneZone(World world, Vector3dc position, RuneType element, float radius,
                    float hitDamage, float pulseDamage, float duration) {
        super(world, position);
        this.element = element;
        this.radius = radius;
        this.hitDamage = hitDamage;
        this.pulseDamage = pulseDamage;
        this.duration = Math.max(0f, duration);
        this.width = 0.4f;
        this.height = 0.4f;
        this.length = 0.4f;
        // Drawn as a flat slab over the footprint.
        this.scale.set(radius * 2f, 0.15f, radius * 2f);
    }

    @Override
    public void update(float deltaTime) {
        age += deltaTime;
        velocity.set(0, 0, 0);
        onGround = true;

        EntityManager em = OwningEntityManager.of(this); // server-spawned: scan the OWNING world
        if (!struck) {
            struck = true;
            if (hitDamage > 0f) RuneStrike.area(this, em, position, radius, element, hitDamage, null);
        }
        if (age > Math.max(duration, FLASH_SECONDS)) {
            alive = false;
            return;
        }
        if (age > duration || pulseDamage <= 0f) return;
        pulseTimer += deltaTime;
        if (pulseTimer >= RUNE_ZONE_PULSE_INTERVAL) {
            pulseTimer -= RUNE_ZONE_PULSE_INTERVAL;
            RuneStrike.area(this, em, position, radius, element, pulseDamage, null);
        }
    }

    public RuneType getElement() { return element; }

    public float getRadius() { return radius; }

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
        return EntityType.RUNE_ZONE;
    }
}
