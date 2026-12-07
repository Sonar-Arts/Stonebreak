package com.stonebreak.mobs.entities;

import static com.stonebreak.player.PlayerConstants.RUNE_ZONE_PULSE_INTERVAL;

import com.stonebreak.fx.HeldFx;
import com.stonebreak.mobs.entities.runes.RuneSpellFx;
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
 *
 * <p>Looks ({@link RuneSpellFx}, client shadows only): a zone that strikes on arrival (a self-burst) flashes the
 * cast and bursts over its area; one with a duration holds the element's pulsing zone FX and refills its area with
 * motes on every pulse until the duration runs out.
 */
public class RuneZone extends Entity {

    /** How long a zone without Duration stays visible after its one strike, in seconds. */
    static final float FLASH_SECONDS = 0.35f;
    /** Height above the zone's centre (the caster's feet) where a self-burst's cast flash plays. */
    private static final double CAST_HEIGHT = 1.2;
    /** Seconds the zone FX fades out over when the zone ends. */
    private static final float ZONE_FADE = 0.4f;

    private final RuneType element;
    private final float radius;
    private final float hitDamage;
    private final float pulseDamage;
    private final float duration;
    private final boolean burstsOnArrival;
    private final float intensity;
    private boolean struck;
    private float pulseTimer;

    // Client shadow visuals (see updateClientVisuals).
    private final HeldFx zoneFx = new HeldFx();
    private boolean visualsStarted;
    private float visualAge;
    private float visualPulseTimer;

    public RuneZone(World world, Vector3dc position, RuneType element, float radius,
                    float hitDamage, float pulseDamage, float duration) {
        this(world, position, element, radius, hitDamage, pulseDamage, duration, hitDamage > 0f,
                RuneSpellFx.intensity(hitDamage > 0f ? hitDamage
                        : pulseDamage / com.stonebreak.player.PlayerConstants.RUNE_ZONE_PULSE_FRACTION));
    }

    /**
     * A client's copy of a zone, from what the spawn replicates: area {@code radius}, {@code duration} (0 = a
     * one-strike flash), whether it {@code burstsOnArrival} and its visual {@code intensity}. Shadows never
     * simulate; the server despawns them.
     */
    public static RuneZone shadow(World world, Vector3dc position, RuneType element, float radius, float duration,
                                  boolean burstsOnArrival, float intensity) {
        return new RuneZone(world, position, element, radius, 0f, 0f, duration, burstsOnArrival, intensity);
    }

    private RuneZone(World world, Vector3dc position, RuneType element, float radius, float hitDamage,
                     float pulseDamage, float duration, boolean burstsOnArrival, float intensity) {
        super(world, position);
        this.element = element;
        this.radius = radius;
        this.hitDamage = hitDamage;
        this.pulseDamage = pulseDamage;
        this.duration = Math.max(0f, duration);
        this.burstsOnArrival = burstsOnArrival;
        this.intensity = intensity;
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

    /** Seconds the zone lingers after its strike; 0 for a one-strike flash. */
    public float getDuration() { return duration; }

    /** Whether it strikes everything inside on arrival (a self-burst), rather than after a bolt already struck. */
    public boolean burstsOnArrival() { return burstsOnArrival; }

    /** The strike's strength for its visuals, see {@link RuneSpellFx#intensity}. */
    public float getVisualIntensity() { return intensity; }

    /**
     * Client shadow: on the first frame, the self-burst (cast flash at the caster's chest, burst over the area)
     * and the lingering zone FX; then motes over the area on each pulse, until the duration has run.
     */
    @Override
    public void updateClientVisuals(float deltaTime) {
        double x = position.x, y = position.y, z = position.z;
        if (!visualsStarted) {
            visualsStarted = true;
            if (burstsOnArrival) {
                RuneSpellFx.cast(element, x, y + CAST_HEIGHT, z, intensity);
                RuneSpellFx.burst(element, x, y, z, radius, intensity);
            }
            if (duration > 0f) {
                RuneSpellFx.configureZone(zoneFx.start(RuneSpellFx.id(element, RuneSpellFx.Kind.ZONE), x, y, z),
                        radius, intensity);
            }
        }
        if (duration <= 0f || !zoneFx.isActive()) {
            return;
        }
        visualAge += deltaTime;
        if (visualAge >= duration) {
            zoneFx.end(ZONE_FADE);
            return;
        }
        visualPulseTimer += deltaTime;
        if (visualPulseTimer >= RUNE_ZONE_PULSE_INTERVAL) {
            visualPulseTimer -= RUNE_ZONE_PULSE_INTERVAL;
            RuneSpellFx.pulse(element, x, y, z, radius, intensity);
        }
    }

    @Override
    public void onRemovedFromWorld() {
        zoneFx.end(ZONE_FADE);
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
        return EntityType.RUNE_ZONE;
    }
}
