package com.stonebreak.mobs.entities;

import static com.stonebreak.player.PlayerConstants.RUNE_KINETIC_PUSH_PER_PIERCE;
import static com.stonebreak.player.PlayerConstants.RUNE_PROJECTILE_SPEED;
import static com.stonebreak.player.PlayerConstants.RUNE_PUSH_LIFT;

import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.ThingsAbi;
import com.stonebreak.abi.ThingsAbi.sbg_flight_state;
import com.stonebreak.abi.ThingsAbi.sbg_rune_bolt_desc;
import com.stonebreak.assets.GameContent;
import com.stonebreak.fx.TrailFx;
import com.stonebreak.mobs.entities.runes.KineticReach;
import com.stonebreak.mobs.entities.runes.RuneSpellFx;
import com.stonebreak.player.combat.magic.runes.RuneEffect;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.player.combat.magic.runes.SpellStep;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;

/**
 * One bolt of a runic spell: it flies up to its {@link RuneEffect}'s range and lands on
 * the first creature or block it meets (after punching through as many creatures as it pierces), or where its range
 * runs out. Landing strikes the creature hit (no radius) or everything within the radius, leaves a lingering
 * {@link RuneZone} there if the spell has one, and tells the spell ({@link #onEnd}) so its next step goes off.
 * All numbers are precomputed by the cast; a Kinetic bolt's hits grow with the way it has flown.
 * How it flies and whom it meets is libstonebreak's ({@code things/shots.cpp}); what it does to them is here.
 *
 * <p>Looks: the element's {@link RuneSpellFx} cast flash where it leaves, its trail in flight and its burst where
 * it lands, sized by the spell's radius and strength. Drawn copies only (client shadows): after landing the bolt
 * lingers a moment so the impact state and final position reach every client.
 */
public class RuneBolt extends Entity {

    /** Replicated visual state when the bolt lands, so a client shadow bursts and hides its core. */
    static final String IMPACT_STATE = "Impact";

    private final RuneEffect effect;
    private final MemorySegment flight;
    private SpellEnd onEnd = SpellEnd.NOTHING;
    private boolean leadsVolley = true;

    // Client shadow visuals (see updateClientVisuals).
    private final List<TrailFx> trails = new ArrayList<>();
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

    public RuneBolt(World world, Vector3dc position, Vector3f direction, RuneEffect effect) {
        super(world, position, desc -> {
            try (Scratch s = Scratch.open()) {
                MemorySegment bolt = s.bytes(sbg_rune_bolt_desc.BYTES);
                sbg_rune_bolt_desc.set_direction(bolt, 0, direction.x);
                sbg_rune_bolt_desc.set_direction(bolt, 1, direction.y);
                sbg_rune_bolt_desc.set_direction(bolt, 2, direction.z);
                sbg_rune_bolt_desc.set_speed(bolt, RUNE_PROJECTILE_SPEED);
                sbg_rune_bolt_desc.set_range(bolt, effect.range());
                sbg_rune_bolt_desc.set_radius(bolt, effect.radius());
                sbg_rune_bolt_desc.set_pierces(bolt, effect.pierce());
                return ThingsAbi.sbg_rune_bolt_create(desc, ThingHost.FUNCTIONS, GameContent.handle(), bolt);
            }
        });
        this.effect = effect;
        flight = ThingHost.values(this, ThingsAbi.sbg_flight_values(handle()), sbg_flight_state.BYTES);
        for (RuneType element : effect.elements()) {
            trails.add(new TrailFx(RuneSpellFx.id(element, RuneSpellFx.Kind.TRAIL)));
        }
    }

    /**
     * A client's copy of a bolt, from what the spawn replicates: its elements, area radius (0 = single target), visual
     * {@code intensity} (see {@link RuneSpellFx#intensity}) and whether it leads its volley (only that one flashes
     * the cast). Shadows never simulate, so only these matter.
     */
    public static RuneBolt shadow(World world, Vector3dc position, List<RuneType> elements, float radius,
                                  float intensity, boolean leadsVolley) {
        RuneBolt bolt = new RuneBolt(world, position, new Vector3f(0, 0, 1), new RuneEffect(elements,
                SpellStep.Form.BOLT, intensity * com.stonebreak.player.PlayerConstants.RUNE_BASE_DAMAGE, 1, 0f, 0,
                radius, 0f, 0f, 1f, false, 0f, 0));
        bolt.leadsVolley = leadsVolley;
        return bolt;
    }

    /** Sets what happens where this bolt ends (the spell's next step). */
    public void onEnd(SpellEnd end) {
        onEnd = end;
    }

    /** Marks a bolt flying beside its volley's lead: it plays no cast flash of its own. */
    public void followVolley() {
        leadsVolley = false;
    }

    /** Whether this is the bolt its volley's cast flash plays for. */
    public boolean leadsVolley() {
        return leadsVolley;
    }

    @Override
    public void update(float deltaTime) {
        ThingHost.tick(this, deltaTime);
    }

    private Vector3f direction() {
        return new Vector3f(sbg_flight_state.get_dir_x(flight), sbg_flight_state.get_dir_y(flight), sbg_flight_state.get_dir_z(flight));
    }

    /** A creature is in its way: whether the spell can strike it. An ally is only cleansed, and the bolt flies on. */
    boolean meets(LivingEntity creature) {
        if (RuneStrike.strikes(creature)) return true;
        RuneStrike.cleanse(creature, effect.elements());
        return false;
    }

    /** It goes through {@code creature}, {@code flown} blocks from where it began. */
    void pierced(LivingEntity creature, float flown) {
        strike(creature, reach(flown));
        pushAlong(creature);
    }

    /**
     * It is over where it is: in {@code struck}, or null, and with everybody in {@code reached} if it has a radius ({@code reached} null: nobody can be
     * asked). Leaves an area if the spell has one, and the spell goes on.
     */
    void landed(LivingEntity struck, float flown, List<ThingHost.Reached> reached) {
        float reach = reach(flown);
        if (effect.radius() > 0f) {
            RuneStrike.area(this, reached, getPosition(), RuneStrike.Blow.blast(effect), distance -> reach, effect.knockback());
        } else {
            strike(struck, reach);
        }
        EntityManager em = effect.leavesZone() ? OwningEntityManager.of(this) : null;
        if (em != null) em.addEntity(RuneZone.leftBy(this, effect, effect.pulseDamage() * reach));
        onEnd.at(getPosition(), direction());
    }

    /** What a hit after so many blocks is multiplied by: Kinetic's grows with the way flown. */
    private float reach(float flown) {
        return KineticReach.multiplier(effect.elements(), flown, effect.range());
    }

    /** The bolt itself hits {@code target}, with a roll of its own. */
    private void strike(LivingEntity target, float reach) {
        RuneStrike.Blow blow = RuneStrike.Blow.direct(effect);
        RuneStrike.hit(this, target, blow, blow.roll(random()), reach, behind());
    }

    /** Kinetic: what the bolt punches through is knocked along its path, harder the more it can pierce. */
    private void pushAlong(LivingEntity pierced) {
        if (!effect.elements().contains(RuneType.KINETIC)) return;
        float push = RUNE_KINETIC_PUSH_PER_PIERCE * effect.pierce();
        Vector3f way = direction();
        pierced.applyKnockback(new Vector3f(way.x, 0f, way.z), push, push * RUNE_PUSH_LIFT);
    }

    /** A point just behind the bolt: where its hit comes from, so a push goes the way it flies. */
    private Vector3d behind() {
        return getPosition().fma(-1.0, direction());
    }

    /** The elements it carries; the first names its look where only one can show. */
    public List<RuneType> getElements() { return effect.elements(); }

    public RuneType getElement() { return effect.element(); }

    /** Area radius of the hit; 0 for a single-target bolt. */
    public float getRadius() { return effect.radius(); }

    /** The hit's strength for its visuals, see {@link RuneSpellFx#intensity}. */
    public float getVisualIntensity() { return RuneSpellFx.intensity(effect.damage()); }

    /** True while the bolt is within {@link #CAST_FLASH_MIN_VIEW_DIST} of the viewer's eye. */
    private boolean nearViewer() {
        com.stonebreak.player.Player viewer = com.stonebreak.core.Game.getPlayer();
        if (viewer == null || viewer.getCamera() == null) return false;
        return viewer.getCamera().getPosition().distanceSquared(getPosition())
                < CAST_FLASH_MIN_VIEW_DIST * CAST_FLASH_MIN_VIEW_DIST;
    }

    /** Whether the bolt has landed and is only lingering (its core is no longer drawn). */
    public boolean isImpacted() { return sbg_flight_state.get_spent(flight) != 0; }

    /**
     * Client shadow: the cast flash on the first frame (where the bolt left the caster), then the trail behind its
     * interpolated motion until it lands.
     */
    @Override
    public void updateClientVisuals(float deltaTime) {
        if (!castShown && (isImpacted() || (castWait += deltaTime) >= CAST_FLASH_MAX_WAIT || !nearViewer())) {
            castShown = true;
            if (leadsVolley) {
                for (RuneType element : effect.elements()) {
                    RuneSpellFx.cast(element, getX(), getY(), getZ(), getVisualIntensity());
                }
            }
        }
        if (isImpacted() || ThingsAbi.sbg_flight_seen(handle()) == 0) return;
        for (TrailFx trail : trails) {
            trail.follow(getX(), getY(), getZ(), -sbg_flight_state.get_head_x(flight), -sbg_flight_state.get_head_y(flight), -sbg_flight_state.get_head_z(flight));
        }
    }

    @Override
    public void updateSceneVisuals(float deltaTime) {
        updateClientVisuals(deltaTime);
        applyNetworkState(networkVisualState());
    }

    @Override
    public void applyNetworkState(String state) {
        if (IMPACT_STATE.equals(state)) {
            sbg_flight_state.set_spent(flight, 1);
            showBurst();
        }
    }

    @Override
    public String networkVisualState() {
        return isImpacted() ? IMPACT_STATE : null;
    }

    /** The trail stops and the element bursts where the bolt is, once. */
    private void showBurst() {
        if (burstShown) return;
        burstShown = true;
        trails.forEach(TrailFx::end);
        for (RuneType element : effect.elements()) {
            RuneSpellFx.burst(element, getX(), getY(), getZ(), effect.radius(), getVisualIntensity());
        }
    }

    @Override
    public void onRemovedFromWorld() {
        trails.forEach(TrailFx::end);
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
    public EntityType getType() {
        return EntityType.RUNE_BOLT;
    }
}
