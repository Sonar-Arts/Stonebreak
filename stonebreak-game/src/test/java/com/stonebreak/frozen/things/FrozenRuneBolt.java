package com.stonebreak.frozen.things;

import com.stonebreak.mobs.entities.*;

import static com.stonebreak.player.PlayerConstants.RUNE_KINETIC_PUSH_PER_PIERCE;
import static com.stonebreak.player.PlayerConstants.RUNE_PROJECTILE_SPEED;
import static com.stonebreak.player.PlayerConstants.RUNE_PUSH_LIFT;

import com.stonebreak.blocks.BlockType;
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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * One bolt of a runic spell: it flies up to its {@link RuneEffect}'s range and lands on
 * the first creature or block it meets (after punching through as many creatures as it pierces), or where its range
 * runs out. Landing strikes the creature hit (no radius) or everything within the radius, leaves a lingering
 * {@link FrozenRuneZone} there if the spell has one, and tells the spell ({@link #onEnd}) so its next step goes off.
 * All numbers are precomputed by the cast; a Kinetic bolt's hits grow with the way it has flown.
 *
 * <p>Looks: the element's {@link RuneSpellFx} cast flash where it leaves, its trail in flight and its burst where
 * it lands, sized by the spell's radius and strength. Drawn copies only (client shadows): after landing the bolt
 * lingers {@link #IMPACT_LINGER} seconds so the impact state and final position reach every client.
 */
public class FrozenRuneBolt extends FrozenEntity {

    /** Seconds past its flight time after which a bolt lands wherever it is. */
    private static final float AGE_SLACK = 1.0f;
    /** The bolt's own half-width: it hits once it touches a creature's model, not only once its centre is inside. */
    private static final float HIT_MARGIN = 0.125f;
    // Sub-steps so a fast bolt cannot tunnel through thin blocks or skip creatures (as FrozenFireBolt).
    private static final float COLLISION_STEP = 0.25f;
    /** How long a landed bolt stays, so clients see it land where it did (as FrozenFireBolt). */
    static final float IMPACT_LINGER = 0.25f;
    /** Replicated visual state when the bolt lands, so a client shadow bursts and hides its core. */
    static final String IMPACT_STATE = "Impact";

    private final Vector3f direction;
    private final RuneEffect effect;
    /** Creatures already punched through. */
    private final Set<LivingEntity> pierced = new HashSet<>();
    private SpellEnd onEnd = SpellEnd.NOTHING;
    private boolean leadsVolley = true;
    private float distanceTraveled;
    private boolean impacted;
    private float impactAge;

    // Client shadow visuals (see updateClientVisuals).
    private final List<TrailFx> trails = new ArrayList<>();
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

    public FrozenRuneBolt(World world, Vector3dc position, Vector3f direction, RuneEffect effect) {
        super(world, position);
        this.direction = new Vector3f(direction).normalize();
        this.effect = effect;
        this.width = 0.25f;
        this.height = 0.25f;
        this.length = 0.25f;
        this.rotation.y = com.openmason.engine.model.ModelFacing.yawToward(this.direction.x, this.direction.z);
        this.scale.set(0.25f, 0.25f, 0.25f);
        for (RuneType element : effect.elements()) {
            trails.add(new TrailFx(RuneSpellFx.id(element, RuneSpellFx.Kind.TRAIL)));
        }
    }

    /**
     * A client's copy of a bolt, from what the spawn replicates: its elements, area radius (0 = single target), visual
     * {@code intensity} (see {@link RuneSpellFx#intensity}) and whether it leads its volley (only that one flashes
     * the cast). Shadows never simulate, so only these matter.
     */
    public static FrozenRuneBolt shadow(World world, Vector3dc position, List<RuneType> elements, float radius,
                                  float intensity, boolean leadsVolley) {
        FrozenRuneBolt bolt = new FrozenRuneBolt(world, position, new Vector3f(0, 0, 1), new RuneEffect(elements,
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
        if (age > effect.range() / RUNE_PROJECTILE_SPEED + AGE_SLACK) {
            land(null);
            return;
        }

        float remaining = RUNE_PROJECTILE_SPEED * deltaTime;
        FrozenEntityManager em = FrozenEntityManager.of(world); // server-spawned: scan the OWNING world
        while (remaining > 0.0f && alive) {
            float stepLen = Math.min(COLLISION_STEP, remaining);
            remaining -= stepLen;
            Vector3d next = new Vector3d(position).fma(stepLen, direction);
            BlockType block = world.getBlockAt(
                    (int) Math.floor(next.x), (int) Math.floor(next.y), (int) Math.floor(next.z));
            // Creatures first: one standing against a wall is reached before the wall is.
            if (em != null && crossCreatures(em, next, stepLen)) return;
            if (block != null && block != BlockType.AIR && !block.passesProjectiles()) { // cuts through grass and flowers
                land(null);
                return;
            }
            // A Glint orb of light on the path goes out; the bolt flies on through it.
            FrozenLightOrb.shatterAlong(em, position, next, 0f, getOwnerPlayerId());
            position.set(next);
            distanceTraveled += stepLen;
            if (distanceTraveled >= effect.range()) {
                land(null);
                return;
            }
        }
    }

    /**
     * Strikes each creature whose model the bolt touches on its way from where it is to {@code next}, nearest first:
     * it punches through as many as it pierces and lands on the next one, where it touched it.
     *
     * @return whether the bolt landed
     */
    private boolean crossCreatures(FrozenEntityManager em, Vector3d next, float stepLen) {
        for (ProjectileSweep.Crossing crossing
                : ProjectileSweep.along(em.living, position, next, HIT_MARGIN, le -> !pierced.contains(le))) {
            LivingEntity le = crossing.entity();
            if (!FrozenRuneStrike.strikes(le)) {
                FrozenRuneStrike.cleanse(le, effect.elements()); // it flies on through an ally
                continue;
            }
            if (pierced.size() >= effect.pierce()) {
                position.lerp(next, crossing.t());
                distanceTraveled += stepLen * crossing.t();
                land(le);
                return true;
            }
            pierced.add(le);
            strike(le);
            pushAlong(le);
        }
        return false;
    }

    /** What a hit landing now is multiplied by: Kinetic's grows with the way flown. */
    private float reach() {
        return KineticReach.multiplier(effect.elements(), distanceTraveled, effect.range());
    }

    /** The bolt itself hits {@code target}, with a roll of its own. */
    private void strike(LivingEntity target) {
        FrozenRuneStrike.Blow blow = FrozenRuneStrike.Blow.direct(effect);
        FrozenRuneStrike.hit(this, target, blow, blow.roll(random()), reach(), behind());
    }

    /** Kinetic: what the bolt punches through is knocked along its path, harder the more it can pierce. */
    private void pushAlong(LivingEntity pierced) {
        if (!effect.elements().contains(RuneType.KINETIC)) return;
        float push = RUNE_KINETIC_PUSH_PER_PIERCE * effect.pierce();
        pierced.applyKnockback(new Vector3f(direction.x, 0f, direction.z), push, push * RUNE_PUSH_LIFT);
    }

    /** A point just behind the bolt: where its hit comes from, so a push goes the way it flies. */
    private Vector3d behind() {
        return new Vector3d(position).fma(-1.0, direction);
    }

    /** Ends the flight here, striking {@code target} (or the area), leaving a zone if the spell has one. */
    private void land(LivingEntity target) {
        impacted = true;
        FrozenEntityManager em = FrozenEntityManager.of(world);
        float reach = reach();
        if (effect.radius() > 0f) {
            FrozenRuneStrike.area(this, em, position, effect.radius(), FrozenRuneStrike.Blow.blast(effect), distance -> reach,
                    effect.knockback());
        } else {
            strike(target);
        }
        if (em != null && effect.leavesZone()) {
            em.addEntity(FrozenRuneZone.leftBy(this, effect, effect.pulseDamage() * reach));
        }
        onEnd.at(new Vector3d(position), direction);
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
            if (leadsVolley) {
                for (RuneType element : effect.elements()) {
                    RuneSpellFx.cast(element, position.x, position.y, position.z, getVisualIntensity());
                }
            }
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
                for (TrailFx trail : trails) {
                    trail.follow(position.x, position.y, position.z, bx / len, by / len, bz / len);
                }
            }
        }
        lastShadowPos.set(position);
    }

    @Override
    public void updateSceneVisuals(float deltaTime) {
        updateClientVisuals(deltaTime);
        applyNetworkState(networkVisualState());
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
        trails.forEach(TrailFx::end);
        for (RuneType element : effect.elements()) {
            RuneSpellFx.burst(element, position.x, position.y, position.z, effect.radius(), getVisualIntensity());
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
