package com.stonebreak.mobs.entities;

import static com.stonebreak.player.PlayerConstants.RUNE_HELD_MIN_SECONDS;
import static com.stonebreak.player.PlayerConstants.RUNE_ZONE_PULSE_INTERVAL;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.fx.HeldFx;
import com.stonebreak.mobs.entities.runes.KineticReach;
import com.stonebreak.mobs.entities.runes.RuneSpellFx;
import com.stonebreak.mobs.entities.runes.ZoneCrawl;
import com.stonebreak.player.combat.magic.runes.RuneEffect;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.player.combat.magic.runes.SpellStep;
import com.stonebreak.rendering.Renderer;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * Where a runic spell works as an area: a burst around the caster, a blast, what a bolt leaves behind, or an area
 * held with the cast key. It strikes everything inside once on arrival (not when a bolt already struck), then pulses
 * while it lasts: for the {@link RuneEffect}'s linger seconds, and before that, when held, for as long as the key is
 * down (at least {@value com.stonebreak.player.PlayerConstants#RUNE_HELD_MIN_SECONDS} s). A held area crawls along the
 * ground to where its caster looks ({@link ZoneCrawl}). When it ends it tells the spell ({@link #onEnd}), whose next
 * step goes off there. All numbers are precomputed by the cast.
 *
 * <p>Looks ({@link RuneSpellFx}, client shadows only): a zone that strikes on arrival flashes the
 * cast and bursts over its area; one that lasts holds each element's pulsing zone FX and refills its area with
 * motes on every pulse (a held one's through a dome, its reach being a sphere) until it ends.
 */
public class RuneZone extends Entity {

    /** The key and view of the caster steering a held area. */
    public interface Steering {
        /** Whether the cast key still holds this area. */
        boolean held();

        /** Writes the caster's eye and unit look; false once the caster is gone. */
        boolean view(Vector3d eye, Vector3f look);
    }

    /** How long a zone that does not last stays visible after its one strike, in seconds. */
    static final float FLASH_SECONDS = 0.35f;
    /** Height above the zone's centre (the caster's feet) where a self-burst's cast flash plays. */
    private static final double CAST_HEIGHT = 1.2;
    /** Seconds the zone FX fades out over when the zone ends. */
    private static final float ZONE_FADE = 0.4f;

    private final RuneEffect effect;
    private final boolean burstsOnArrival;
    private final float pulseInterval;
    private final float intensity;
    private boolean struck;
    private float pulseTimer;
    /** Null unless held: who steers it. Once let go it lingers where it lies. */
    private Steering steering;
    private boolean released;
    private float sinceRelease;
    private SpellEnd onEnd = SpellEnd.NOTHING;
    private int castId;

    // Client shadow visuals (see updateClientVisuals).
    private final List<HeldFx> zoneFx = new ArrayList<>();
    private boolean visualsStarted;
    private float visualAge;
    private float visualPulseTimer;

    /** The area of {@code effect} going off at {@code position}; a held one stays only while {@link #steerBy steered}. */
    public RuneZone(World world, Vector3dc position, RuneEffect effect) {
        this(world, position, effect, true, effect.interval(), RuneSpellFx.intensity(effect.damage()));
    }

    /**
     * What {@code bolt} leaves where it landed: the bolt struck already, so it only pulses, for {@code pulseDamage}
     * (the effect's, after the way the bolt flew).
     */
    static RuneZone leftBy(RuneBolt bolt, RuneEffect effect, float pulseDamage) {
        RuneEffect left = new RuneEffect(effect.elements(), effect.form(), 0f, 0, 0f, 0, effect.radius(),
                effect.linger(), pulseDamage, RUNE_ZONE_PULSE_INTERVAL, false, 0f,
                effect.intModifier());
        RuneZone zone = new RuneZone(bolt.getWorld(), bolt.getPosition(), left, false, RUNE_ZONE_PULSE_INTERVAL,
                RuneSpellFx.intensity(effect.damage()));
        zone.setOwnerPlayerId(bolt.getOwnerPlayerId());
        return zone;
    }

    /**
     * A client's copy of a zone, from what the spawn replicates: its elements, area {@code radius}, seconds it lingers
     * (0 = a one-strike flash), pulse {@code interval}, whether it is {@code held} or {@code burstsOnArrival}, and its
     * visual {@code intensity}. Shadows never simulate; the server moves and despawns them.
     */
    public static RuneZone shadow(World world, Vector3dc position, List<RuneType> elements, float radius, float linger,
                                  float interval, boolean held, boolean burstsOnArrival, float intensity) {
        return new RuneZone(world, position, new RuneEffect(elements, SpellStep.Form.BLAST, 0f, 0, 0f, 0, radius,
                linger, 0f, interval, held, 0f, 0), burstsOnArrival, interval, intensity);
    }

    private RuneZone(World world, Vector3dc position, RuneEffect effect, boolean burstsOnArrival, float pulseInterval,
                     float intensity) {
        super(world, position);
        this.effect = effect;
        this.burstsOnArrival = burstsOnArrival;
        this.pulseInterval = pulseInterval;
        this.intensity = intensity;
        float radius = effect.radius();
        this.width = 0.4f;
        this.height = 0.4f;
        this.length = 0.4f;
        // Drawn as a flat slab over the footprint.
        this.scale.set(radius * 2f, 0.15f, radius * 2f);
    }

    /** Hands a held area to its caster. */
    public void steerBy(Steering steering) {
        this.steering = steering;
    }

    /** Tells which of its caster's casts it belongs to, so the caster's client knows its held area is out. */
    public void setCastId(int castId) {
        this.castId = castId;
    }

    public int getCastId() { return castId; }

    /** Sets what happens where this area ends (the spell's next step). */
    public void onEnd(SpellEnd end) {
        onEnd = end;
    }

    @Override
    public void update(float deltaTime) {
        age += deltaTime;
        velocity.set(0, 0, 0);
        onGround = true;

        EntityManager em = OwningEntityManager.of(this); // server-spawned: scan the OWNING world
        if (!struck) {
            struck = true;
            if (burstsOnArrival) {
                strike(em, RuneStrike.Blow.blast(effect), effect.knockback());
            }
        }
        if (!released) {
            released = !holdOn(deltaTime);
        } else {
            sinceRelease += deltaTime;
        }
        if (released && sinceRelease >= (effect.held() ? effect.linger() : Math.max(effect.linger(), FLASH_SECONDS))) {
            alive = false;
            onEnd.at(new Vector3d(position), null);
            return;
        }
        if (effect.pulseDamage() <= 0f || (released && sinceRelease >= effect.linger())) return;
        pulseTimer += deltaTime;
        while (pulseTimer >= pulseInterval) {
            pulseTimer -= pulseInterval;
            strike(em, RuneStrike.Blow.pulse(effect), 0f);
        }
    }

    /**
     * Strikes everything inside. Kinetic's hit grows with the distance from the centre, unless a bolt left this area:
     * its way already counted when it landed.
     */
    private void strike(EntityManager em, RuneStrike.Blow blow, float knockback) {
        RuneStrike.Reach reach = effect.form().flies() ? distance -> 1f
                : distance -> KineticReach.multiplier(effect.elements(), distance, effect.radius());
        RuneStrike.area(this, em, position, effect.radius(), blow, reach, knockback);
    }

    /** One tick of a held area: crawls where its caster looks. False once let go (or never held). */
    private boolean holdOn(float deltaTime) {
        if (!effect.held() || steering == null) return false;
        Vector3d eye = new Vector3d();
        Vector3f look = new Vector3f();
        if (!steering.view(eye, look)) return false;
        if (!steering.held() && age >= RUNE_HELD_MIN_SECONDS) return false;
        ZoneCrawl.step(deltaTime, position, eye, look, this::solidAt);
        return true;
    }

    private boolean solidAt(double x, double y, double z) {
        BlockType b = world.getBlockAt((long) Math.floor(x), (long) Math.floor(y), (long) Math.floor(z));
        return b != null && b.isSolid();
    }

    /** The elements it strikes with; the first names its look where only one can show. */
    public List<RuneType> getElements() { return effect.elements(); }

    public RuneType getElement() { return effect.element(); }

    public float getRadius() { return effect.radius(); }

    /** Seconds the zone lingers after its strike (held: after the release); 0 for a one-strike flash. */
    public float getLinger() { return effect.linger(); }

    public float getPulseInterval() { return pulseInterval; }

    /** Whether its caster holds (and steers) it, or did until it was let go. */
    public boolean isHeld() { return effect.held(); }

    /** Whether it strikes everything inside on arrival, rather than after a bolt already struck. */
    public boolean burstsOnArrival() { return burstsOnArrival; }

    /** The strike's strength for its visuals, see {@link RuneSpellFx#intensity}. */
    public float getVisualIntensity() { return intensity; }

    /**
     * Client shadow: on the first frame, the burst (cast flash at the caster's chest, burst over the area)
     * and the lasting zone FX, which follows the area as it moves; then motes over the area on each pulse. A held
     * area lasts until the server takes it away.
     */
    @Override
    public void updateClientVisuals(float deltaTime) {
        double x = position.x, y = position.y, z = position.z;
        float radius = effect.radius();
        boolean lasts = effect.held() || effect.linger() > 0f;
        if (!visualsStarted) {
            visualsStarted = true;
            for (RuneType element : effect.elements()) {
                if (burstsOnArrival) {
                    RuneSpellFx.cast(element, x, y + CAST_HEIGHT, z, intensity);
                    RuneSpellFx.burst(element, x, y, z, radius, intensity);
                }
                if (lasts) {
                    HeldFx fx = new HeldFx();
                    RuneSpellFx.configureZone(fx.start(RuneSpellFx.id(element, RuneSpellFx.Kind.ZONE), x, y, z),
                            radius, intensity);
                    zoneFx.add(fx);
                }
            }
        }
        if (zoneFx.isEmpty()) {
            return;
        }
        visualAge += deltaTime;
        if (!effect.held() && visualAge >= effect.linger()) {
            endZoneFx();
            return;
        }
        for (HeldFx fx : zoneFx) {
            if (fx.current() != null) fx.current().move(x, y, z);
        }
        visualPulseTimer += deltaTime;
        if (visualPulseTimer >= pulseInterval) {
            visualPulseTimer %= pulseInterval;
            for (RuneType element : effect.elements()) {
                RuneSpellFx.pulse(element, x, y, z, radius, intensity, effect.held());
            }
        }
    }

    @Override
    public void updateSceneVisuals(float deltaTime) {
        updateClientVisuals(deltaTime);
    }

    private void endZoneFx() {
        zoneFx.forEach(fx -> fx.end(ZONE_FADE));
        zoneFx.clear();
    }

    @Override
    public void onRemovedFromWorld() {
        endZoneFx();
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
