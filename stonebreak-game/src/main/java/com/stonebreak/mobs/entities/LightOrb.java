package com.stonebreak.mobs.entities;

import static com.stonebreak.player.PlayerConstants.RUNE_LIGHT_ORB_BRIGHTEN_SECONDS;
import static com.stonebreak.player.PlayerConstants.RUNE_LIGHT_ORB_FADE_SECONDS;
import static com.stonebreak.player.PlayerConstants.RUNE_LIGHT_ORB_SECONDS;

import com.openmason.engine.rendering.particles.FxInstance;
import com.stonebreak.fx.Fx;
import com.stonebreak.fx.FxParams;
import com.stonebreak.fx.HeldFx;
import com.stonebreak.mobs.entities.runes.LightOrbFollow;
import com.stonebreak.mobs.entities.runes.RuneSpellFx;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.rendering.Renderer;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The Glint cantrip's (Luminosity) summoned orb of light. It leaves its caster's index fingertip, brightens over
 * {@value com.stonebreak.player.PlayerConstants#RUNE_LIGHT_ORB_BRIGHTEN_SECONDS} s and floats by the caster's head
 * (the top right of the first-person view), trailing their movement on a slow spring ({@link LightOrbFollow}). It
 * shines {@value com.stonebreak.player.PlayerConstants#RUNE_LIGHT_ORB_SECONDS} s, dimming over the last
 * {@value com.stonebreak.player.PlayerConstants#RUNE_LIGHT_ORB_FADE_SECONDS}; a recast {@link #refresh refreshes}
 * it. A projectile or a melee blow from anyone but its caster puts it out ({@link #shatter}): it bursts and is gone.
 *
 * <p>Server-authoritative: the server's orb follows the caster's reported eye and look ({@link Anchor}), and is the
 * one blows and projectiles strike. Its client shadows draw it (the orb FX and a point light, {@link #lit()}); the
 * caster's own client draws its orb where its own spring puts it, stepped every frame from the camera, so the light
 * in its view moves smoothly rather than at the network's rate. Everyone else sees the server's orb.
 */
public class LightOrb extends Entity {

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
    /** Replicated (EntityAnimS2C) when the orb is put out, so its shadows burst. */
    static final String SHATTER_STATE = "Shatter";
    /** Replicated on every refresh as this prefix + the refresh count, so shadows restart their clocks. */
    static final String LIT_STATE_PREFIX = "Lit:";
    /** How long a shattered orb stays, so the shatter reaches every client before it despawns. */
    static final float SHATTER_LINGER = 0.2f;
    /** Size of the orb's box, blocks: what blows and projectiles must touch. */
    static final float SIZE = 0.4f;
    /** A gentle float up and down on the drawn orb, blocks and Hz. */
    private static final double BOB_HEIGHT = 0.03, BOB_HZ = 0.35;
    private static final float FX_FADE = 0.35f;

    /** Every orb a client draws this frame (its shadows, and a local orb when there is no session): the lights. */
    private static final Set<LightOrb> LIT = Collections.synchronizedSet(new LinkedHashSet<>());

    private final Anchor anchor;
    private final LightOrbFollow follow;
    private final Vector3d eye = new Vector3d();
    private final Vector3f look = new Vector3f();
    /** Seconds of light left (the server's clock; a shadow keeps its own, {@link #shownLeft}). */
    private float secondsLeft;
    private int refreshes;
    private boolean shattered;
    private float shatterAge;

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
        super(world, position);
        this.anchor = anchor;
        this.follow = new LightOrbFollow(position);
        this.secondsLeft = secondsLeft;
        this.shownLeft = secondsLeft;
        this.shown.set(position);
        this.width = SIZE;
        this.height = SIZE;
        this.length = SIZE;
        this.scale.set(SIZE, SIZE, SIZE);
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
        age += deltaTime;
        velocity.set(0, 0, 0);
        onGround = false;
        if (shattered) {
            shatterAge += deltaTime;
            if (shatterAge >= SHATTER_LINGER) alive = false;
            return;
        }
        secondsLeft -= deltaTime;
        if (secondsLeft <= 0f || anchor == null || !anchor.read(eye, look)) {
            alive = false;
            return;
        }
        follow.step(deltaTime, eye, look, this::solidAt);
        position.set(follow.position());
        // No session: this orb lives in the drawn world and draws itself (a server's never does).
        if (!isNetworkShadow() && world != null && world == com.stonebreak.core.Game.getWorld()) {
            updateClientVisuals(deltaTime);
        }
    }

    private boolean solidAt(double x, double y, double z) {
        if (world == null) return false;
        com.stonebreak.blocks.BlockType b = world.getBlockAt((long) Math.floor(x), (long) Math.floor(y),
                (long) Math.floor(z));
        return b != null && b.isSolid();
    }

    /** A recast while the orb shines: its full time again. False once it has been put out. */
    public boolean refresh() {
        if (shattered || !alive) return false;
        secondsLeft = RUNE_LIGHT_ORB_SECONDS;
        shownLeft = RUNE_LIGHT_ORB_SECONDS; // a sessionless orb's own clock (a shadow's restarts on the replicated count)
        refreshes++;
        return true;
    }

    /** Puts the orb out (a blow or a projectile): it bursts and is gone. False when it already was. */
    public boolean shatter() {
        if (shattered || !alive) return false;
        shattered = true;
        shatterAge = 0f;
        return true;
    }

    /** Whether the orb was put out (it lingers a moment so its shadows see it burst). */
    public boolean isShattered() {
        return shattered;
    }

    /** Seconds of light left on the server's clock. */
    public float getSecondsLeft() {
        return Math.max(0f, secondsLeft);
    }

    /** Centred on the orb (an entity's box otherwise stands on its position). */
    @Override
    public BoundingBox getBoundingBox() {
        double h = SIZE * 0.5;
        return new BoundingBox(position.x - h, position.y - h, position.z - h,
                position.x + h, position.y + h, position.z + h);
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
        Vector3d dir = new Vector3d(to).sub(from);
        Vector3d mid = new Vector3d(from).add(to).mul(0.5);
        double reach = dir.length() * 0.5 + SIZE + margin;
        for (Entity e : em.getEntitiesInRange(mid, reach)) {
            if (!(e instanceof LightOrb orb) || !orb.isAlive() || orb.shattered) continue;
            if (shooterPlayerId >= 0 && orb.getOwnerPlayerId() == shooterPlayerId) continue;
            if (orb.getBoundingBox().expand(margin).rayIntersect(from, dir) <= 1f) {
                return orb.shatter();
            }
        }
        return false;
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
            if (ownView == null) ownView = new LightOrbFollow(position);
            ownView.step(dt, viewer.getRaycastEngine().eyeOrigin(), viewer.getCamera().getFront(), this::solidAt);
            shown.set(ownView.position());
        } else {
            shown.set(position);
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
            shattered = true;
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
        return shattered ? SHATTER_STATE : LIT_STATE_PREFIX + refreshes;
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
        if (shattered) showBurst();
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
    public void render(Renderer renderer) {
        // Drawn by its FX alone (EntityRenderer skips it).
    }

    @Override
    public EntityType getType() {
        return EntityType.LIGHT_ORB;
    }
}
