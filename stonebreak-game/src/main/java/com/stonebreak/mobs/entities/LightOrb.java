package com.stonebreak.mobs.entities;

import static com.stonebreak.player.PlayerConstants.RUNE_LIGHT_ORB_BRIGHTEN_SECONDS;
import static com.stonebreak.player.PlayerConstants.RUNE_LIGHT_ORB_FADE_SECONDS;
import static com.stonebreak.player.PlayerConstants.RUNE_LIGHT_ORB_SECONDS;

import com.openmason.engine.rendering.particles.FxInstance;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.ThingsAbi;
import com.stonebreak.abi.ThingsAbi.sbg_orb_state;
import com.stonebreak.assets.GameContent;
import com.stonebreak.fx.Fx;
import com.stonebreak.fx.FxParams;
import com.stonebreak.fx.HeldFx;
import com.stonebreak.mobs.entities.runes.LightOrbFollow;
import com.stonebreak.mobs.entities.runes.RuneSpellFx;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.lang.foreign.MemorySegment;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The Glint cantrip's (Luminosity) summoned orb of light. It leaves its caster's index fingertip, brightens over
 * {@value com.stonebreak.player.PlayerConstants#RUNE_LIGHT_ORB_BRIGHTEN_SECONDS} s and floats by the caster's head
 * (the top right of the first-person view), trailing their movement on a slow spring ({@code things/orbs.cpp}). It
 * shines {@value com.stonebreak.player.PlayerConstants#RUNE_LIGHT_ORB_SECONDS} s, dimming over the last
 * {@value com.stonebreak.player.PlayerConstants#RUNE_LIGHT_ORB_FADE_SECONDS}; a recast {@link #refresh refreshes}
 * it. A projectile or a melee blow from anyone but its caster puts it out ({@link #shatter}): it bursts and is gone.
 *
 * <p>Server-authoritative: the server's orb follows the caster's reported eye and look ({@link Anchor}), and is the
 * one blows and projectiles strike. Its client shadows draw it (the orb FX and a point light, {@link #lit()}); the
 * caster's own client draws its orb where its own spring puts it, stepped every frame from the camera, so the light
 * in its view moves smoothly rather than at the network's rate. Everyone else sees the server's orb.
 */
public class LightOrb extends Entity implements ThingHost.Watched {

    /** What the orb follows: its caster's eye and look, while the caster is in the world. */
    @FunctionalInterface
    public interface Anchor {
        /** Writes the caster's eye position and look direction; false once the caster is gone (or dead). */
        boolean read(Vector3d eye, Vector3f look);
    }

    /** The orb's FX (shipped {@code SB_Rune_Luminosity_Orb.sbfx}): a ball of light, bright by its intensity. */
    public static final String ORB_FX = "stonebreak:rune_luminosity_orb";
    /** Float parameter of {@link #ORB_FX}: the size multiplier (1 as authored). */
    static final String PARAM_SCALE = "scale";
    /** {@link #PARAM_SCALE} of the caster's own orb in first person: it floats a block from the eye. */
    static final float OWN_VIEW_SCALE = 0.55f;
    /** Replicated visual state when the orb is put out, so its shadows burst. */
    static final String SHATTER_STATE = "Shatter";
    /** Replicated on every refresh as this prefix + the refresh count, so shadows restart their clocks. */
    static final String LIT_STATE_PREFIX = "Lit:";
    /** Size of the orb's box, blocks: what blows and projectiles must touch. */
    static final float SIZE = ThingsAbi.SBG_ORB_SIZE;
    /** A gentle float up and down on the drawn orb, blocks and Hz. */
    private static final double BOB_HEIGHT = 0.03, BOB_HZ = 0.35;
    private static final float FX_FADE = 0.35f;

    /** Every orb a client draws this frame (its shadows, and a local orb when there is no session): the lights. */
    private static final Set<LightOrb> LIT = Collections.synchronizedSet(new LinkedHashSet<>());

    private final Anchor anchor;
    /** {@code sbg_orb_state}, in the entity: the server's clock, and whether it was put out. A shadow keeps a clock of its own, {@link #shownLeft}. */
    private final MemorySegment orb;

    // Client visuals (see updateClientVisuals).
    private final HeldFx orbFx = new HeldFx();
    /** The caster's own orb, stepped from its camera; null until the first frame, and for anyone else's orb. */
    private LightOrbFollow ownView;
    private final Vector3d shown = new Vector3d();
    private float shownAge;
    private float shownLeft;
    /**
     * The refresh the shadow last saw: a higher one restarts its clock. -1 until the first state arrives, which only
     * records the count (a late joiner's spawn already carries the seconds left).
     */
    private int shownRefreshes = -1;
    private float brightness;
    private boolean burstShown;

    /** A live orb at {@code position} (the caster's fingertip) following {@code anchor}. */
    public LightOrb(World world, Vector3dc position, Anchor anchor) {
        this(world, position, anchor, RUNE_LIGHT_ORB_SECONDS);
    }

    private LightOrb(World world, Vector3dc position, Anchor anchor, float secondsLeft) {
        super(world, position, desc -> ThingsAbi.sbg_orb_create(desc, ThingHost.FUNCTIONS, GameContent.handle(), secondsLeft));
        orb = ThingHost.values(this, ThingsAbi.sbg_orb_values(handle()), sbg_orb_state.BYTES);
        this.anchor = anchor;
        this.shownLeft = secondsLeft;
        this.shown.set(getPosition());
    }

    /**
     * A client's copy of an orb, from what the spawn replicates: its caster and the seconds of light it has left.
     * Shadows never simulate; the server moves and despawns them.
     */
    public static LightOrb shadow(World world, Vector3dc position, int ownerPlayerId, float secondsLeft) {
        LightOrb orb = new LightOrb(world, position, null,
                Math.clamp(secondsLeft, 0f, RUNE_LIGHT_ORB_SECONDS));
        orb.setOwnerPlayerId(ownerPlayerId);
        return orb;
    }

    @Override
    public void update(float deltaTime) {
        ThingHost.tick(this, deltaTime);
    }

    @Override
    public int sees(Vector3d eye, Vector3f look) {
        return anchor != null && anchor.read(eye, look) ? ThingsAbi.SBG_SEES : ThingsAbi.SBG_SEES_NOTHING;
    }

    private boolean solidAt(double x, double y, double z) {
        if (world == null) return false;
        com.stonebreak.blocks.BlockType b = world.getBlockAt((long) Math.floor(x), (long) Math.floor(y),
                (long) Math.floor(z));
        return b != null && b.isSolid();
    }

    /** A recast while the orb shines: its full time again. False once it has been put out. */
    public boolean refresh() {
        if (EntityHost.check(ThingsAbi.sbg_orb_relight(handle(), RUNE_LIGHT_ORB_SECONDS)) == 0) return false;
        shownLeft = RUNE_LIGHT_ORB_SECONDS; // a sessionless orb's own clock (a shadow's restarts on the replicated count)
        return true;
    }

    /** Puts the orb out (a blow or a projectile): it bursts and is gone. False when it already was. */
    public boolean shatter() {
        return EntityHost.check(ThingsAbi.sbg_orb_put_out(handle())) != 0;
    }

    /** Whether the orb was put out (it lingers a moment so its shadows see it burst). */
    public boolean isShattered() {
        return sbg_orb_state.get_out(orb) != 0;
    }

    /** Seconds of light left on the server's clock. */
    public float getSecondsLeft() {
        return Math.max(0f, sbg_orb_state.get_left(orb));
    }

    /** Centred on the orb (an entity's box otherwise stands on its position). */
    @Override
    public BoundingBox getBoundingBox() {
        double h = SIZE * 0.5;
        return new BoundingBox(getX() - h, getY() - h, getZ() - h,
                getX() + h, getY() + h, getZ() + h);
    }

    /**
     * Puts out the first orb the segment {@code from → to} (a projectile's path this step) passes through, grown by
     * {@code margin}; never one of {@code shooterPlayerId}'s own (a player's own shot drifting through its own light
     * would be an accident). Mobs pass -1. The projectile flies on: a ball of light stops nothing.
     *
     * @return whether an orb was put out
     */
    public static boolean shatterAlong(EntityManager em, Vector3dc from, Vector3dc to, float margin,
                                       int shooterPlayerId) {
        if (em == null || from == null || to == null) return false;
        try (Scratch s = Scratch.open()) {
            MemorySegment all = em.handle(), some = MemorySegment.NULL;
            int count = 0;
            if (all == null) { // a stub that only names its entities
                all = MemorySegment.NULL;
                double reach = from.distance(to) * 0.5 + SIZE + margin;
                java.util.List<Entity> named = em.getEntitiesInRange(new Vector3d(from).add(to).mul(0.5), reach);
                some = ThingHost.handles(named);
                count = named.size();
            }
            return EntityHost.check(ThingsAbi.sbg_orbs_shot(all, some, count, s.point(from), s.point(to), margin, shooterPlayerId)) != 0;
        }
    }

    // ── client visuals ────────────────────────────────────────────────────────────────────────

    /**
     * Client shadow (or a sessionless local orb): the orb FX where the orb is seen, brightening after it leaves the
     * fingertip and dimming over its last seconds, and its light ({@link #lit()}). The caster's own orb is seen where
     * its own camera-stepped spring puts it.
     */
    @Override
    public void updateClientVisuals(float deltaTime) {
        if (burstShown) return;
        float dt = Float.isFinite(deltaTime) && deltaTime > 0f ? deltaTime : 0f;
        shownAge += dt;
        shownLeft -= dt;
        com.stonebreak.player.Player viewer = com.stonebreak.core.Game.getPlayer();
        boolean own = viewer != null && isOwnedBy(com.stonebreak.network.MultiplayerSession.localPlayerId());
        if (own && !viewer.isDead()) {
            if (ownView == null) ownView = new LightOrbFollow(getPosition());
            ownView.step(dt, viewer.getRaycastEngine().eyeOrigin(), viewer.getCamera().getFront(), this::solidAt);
            shown.set(ownView.position());
        } else {
            shown.set(getPosition());
        }
        shown.y += BOB_HEIGHT * Math.sin(shownAge * BOB_HZ * 2 * Math.PI);
        brightness = brightness(shownAge, shownLeft);
        LIT.add(this);

        FxInstance fx = orbFx.current();
        if (fx == null) {
            if (orbFx.isActive()) return; // it played out early (FX swapped): don't restart it
            fx = orbFx.start(ORB_FX, shown.x, shown.y, shown.z);
            if (fx == null) return;
        } else {
            fx.move(shown.x, shown.y, shown.z);
        }
        FxParams.setFloat(fx, fx.system(), com.stonebreak.fx.FxRuntime.PARAM_INTENSITY,
                brightness);
        FxParams.setFloat(fx, fx.system(), PARAM_SCALE,
                own && viewer != null && !viewer.isThirdPerson() ? OWN_VIEW_SCALE : 1f);
    }

    /** True when the orb is {@code playerId}'s: the caster's own (no session: the local player's, id -1 both). */
    private boolean isOwnedBy(int playerId) {
        return getOwnerPlayerId() == playerId;
    }

    /**
     * How bright the orb shines, 0..1: rising over {@value com.stonebreak.player.PlayerConstants#RUNE_LIGHT_ORB_BRIGHTEN_SECONDS}
     * s from the fingertip, then full until its last
     * {@value com.stonebreak.player.PlayerConstants#RUNE_LIGHT_ORB_FADE_SECONDS} s, over which it dims to nothing.
     */
    static float brightness(float age, float secondsLeft) {
        float rise = Math.clamp(age / RUNE_LIGHT_ORB_BRIGHTEN_SECONDS, 0f, 1f);
        rise = rise * rise * (3f - 2f * rise);
        float fade = Math.clamp(secondsLeft / RUNE_LIGHT_ORB_FADE_SECONDS, 0f, 1f);
        return rise * fade;
    }

    @Override
    public void applyNetworkState(String state) {
        if (SHATTER_STATE.equals(state)) {
            sbg_orb_state.set_out(orb, 1);
            showBurst();
        } else if (state != null && state.startsWith(LIT_STATE_PREFIX)) {
            int n;
            try {
                n = Integer.parseInt(state.substring(LIT_STATE_PREFIX.length()));
            } catch (NumberFormatException e) {
                return;
            }
            if (shownRefreshes < 0) {
                shownRefreshes = n;
            } else if (n > shownRefreshes) {
                shownRefreshes = n;
                shownLeft = RUNE_LIGHT_ORB_SECONDS; // refreshed: full time again (it stays bright, no re-rise)
            }
        }
    }

    @Override
    public String networkVisualState() {
        return isShattered() ? SHATTER_STATE : LIT_STATE_PREFIX + sbg_orb_state.get_relit(orb);
    }

    /** The orb is put out where it is seen: a burst of light, and the orb gone. */
    private void showBurst() {
        if (burstShown) return;
        burstShown = true;
        LIT.remove(this);
        orbFx.end(0f);
        RuneSpellFx.burst(RuneType.LUMINOSITY, shown.x, shown.y, shown.z, 0f, 1f);
    }

    @Override
    public void onRemovedFromWorld() {
        if (isShattered()) showBurst();
        LIT.remove(this);
        orbFx.end(FX_FADE);
    }

    /**
     * Every orb a client draws (main thread; DynamicLights ranks their lights with the torches). An orb of a world no
     * longer drawn (left for the menu or another world: the manager's teardown never removes live entities) or one
     * gone out is dropped here, so it neither lights the next world nor keeps the old one alive.
     */
    public static Iterable<LightOrb> lit() {
        World drawn = com.stonebreak.core.Game.getWorld();
        synchronized (LIT) {
            LIT.removeIf(orb -> !orb.isAlive() || orb.world != drawn);
            return java.util.List.copyOf(LIT);
        }
    }

    /** Where the orb is seen this frame (its light's position). */
    public Vector3d shownPosition(Vector3d dest) {
        return dest.set(shown);
    }

    /** How bright the orb is seen this frame, 0..1. */
    public float shownBrightness() {
        return brightness;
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
    public boolean despawnsWhenFar() {
        return false;
    }

    @Override
    public EntityType getType() {
        return EntityType.LIGHT_ORB;
    }
}
