package com.stonebreak.mobs.entities.runes;

import com.openmason.engine.rendering.particles.FxInstance;
import com.stonebreak.fx.Fx;
import com.stonebreak.fx.FxParams;
import com.stonebreak.fx.HeldFx;
import com.stonebreak.player.animation.PlayerGesture;
import org.joml.Vector3dc;
import org.joml.Vector3fc;

/**
 * What a body's cast gesture shows in its hand while it winds up: the Gust cantrip's gust gathering on the open
 * left palm ({@value #GUST_GATHER}), the Surge cantrip's (Kinetic) runes conjured there ({@value #KINETIC_GATHER}), or the Rot
 * cantrip's (Blight) murk held in the curling fingers ({@value #BLIGHT_GATHER}), or the Spark cantrip's (Electricity)
 * sparks crackling by the palm from the snap on ({@value #SPARK_GATHER}), grown
 * by its {@value #PARAM_CHARGE} parameter as the wind-up nears the release and let go (fading) at the release, when
 * the bolt takes over (or the fist closes on the runes). One per body (the local player, each remote
 * player); client-only, main thread, a no-op while FX are off.
 */
public final class GestureFx {

    /** The gathering gust: a whirl and wind streaks over the palm (shipped {@code SB_Rune_Wind_Gather.sbfx}). */
    public static final String GUST_GATHER = "stonebreak:rune_wind_gather";
    /**
     * The Surge cantrip's (Kinetic) runes: sigils circling over the palm until the fist closes on them (shipped
     * {@code SB_Rune_Kinetic_Gather.sbfx}).
     */
    public static final String KINETIC_GATHER = "stonebreak:rune_kinetic_gather";
    /**
     * The Rot cantrip's (Blight) murk: a dark knot of miasma in the curled fingers, shedding spores and drips, that
     * tightens as the grip closes (shipped {@code SB_Rune_Blight_Gather.sbfx}).
     */
    public static final String BLIGHT_GATHER = "stonebreak:rune_blight_gather";
    /**
     * The Spark cantrip's (Electricity) charge: a tight ball of sparks that crackles into being close to the palm on
     * the snap and rides the swing into the finger gun (shipped {@code SB_Rune_Electricity_Gather.sbfx}); the bolt leaves the fingertip.
     */
    public static final String SPARK_GATHER = "stonebreak:rune_electricity_gather";
    /**
     * The Ember cantrip's (Fire) rune condensing in the curling fingers: a tight, brightening knot of flame held at the
     * palm through the wind-up (shipped {@code SB_Rune_Fire_Gather.sbfx}).
     */
    public static final String EMBER_GATHER = "stonebreak:rune_fire_gather";
    /**
     * The Ember cantrip's flame: a jet out of the palm along the aim, from the wind-up's release for as long as the
     * caster holds it ({@link PlayerGesture#CAST_EMBER_HOLD}); shipped {@code SB_Rune_Fire_Jet.sbfx}, aimed by its
     * {@value #PARAM_DIRECTION} parameter.
     */
    public static final String EMBER_JET = "stonebreak:rune_fire_jet";
    /** Vector parameter: the way a jet blows (unit, world). */
    public static final String PARAM_DIRECTION = "direction";
    /** Float parameter: 0 at the start of the wind-up, 1 at the throw. */
    public static final String PARAM_CHARGE = "charge";
    /** Float parameter: the gust's size multiplier (1 as authored). */
    public static final String PARAM_SCALE = "scale";
    /**
     * {@link #PARAM_SCALE} for the first-person view: the palm is a hand's width from the eye there, where the
     * authored gust (sized to read on a body seen from a few blocks) filled the view.
     */
    public static final float FIRST_PERSON_SCALE = 0.5f;
    /**
     * How far off the palm's surface the gust's centre sits, blocks, along the way the palm faces (it is held palm up
     * through the wind-up): the whirl rests on the palm.
     */
    public static final double ON_PALM = 0.04;
    /** How far past the index fingertip a gathering reaching for it aims, blocks (clear of the finger). */
    public static final double PAST_FINGERTIP = 0.02;
    private static final float FADE = 0.12f;

    private final HeldFx held = new HeldFx();
    /** The flame jet: separate from the gathering, it lives across the wind-up's switch into the hold. */
    private final HeldFx jet = new HeldFx();
    private PlayerGesture gesture = PlayerGesture.NONE;
    /** Whether the held gust plays in the first-person FX. */
    private boolean firstPerson;
    private float time;

    /**
     * One frame of the body's {@code current} gesture with its gust at {@code palm} (the point {@link #ON_PALM} off the
     * left palm; null = not known this frame: the gust waits where it is, or starts once the palm is known), drawn at
     * {@code scale} of its authored size. {@code firstPerson}: the body is the local player seen in first person - the
     * gust plays into the first-person FX, drawn with the arms (the hand is drawn over the world, which would hide it).
     */
    public void update(float deltaTime, PlayerGesture current, Vector3dc palm, float scale, boolean firstPerson) {
        update(deltaTime, current, palm, scale, firstPerson, null, null);
    }

    /**
     * {@link #update(float, PlayerGesture, Vector3dc, float, boolean)}, plus the flame of a channelled gesture (the
     * Ember cantrip's) leaving {@code flameFrom} along {@code flameDir} (unit; either null = not known this frame: the
     * flame stays where it was). The flame plays in the world FX even in first person: it reaches far past the hand,
     * whose drawn copy hides its root.
     */
    public void update(float deltaTime, PlayerGesture current, Vector3dc palm, float scale, boolean firstPerson,
                       Vector3dc flameFrom, Vector3fc flameDir) {
        if (current == null) current = PlayerGesture.NONE;
        if (current != gesture) {
            held.end(FADE);
            gesture = current;
            time = 0f;
        } else if (Float.isFinite(deltaTime) && deltaTime > 0f) {
            time += deltaTime;
        }
        updateJet(flameFrom, flameDir, firstPerson ? FIRST_PERSON_JET_SCALE : 1f);
        String id = gatherFx(gesture);
        if (id == null || time >= gesture.releaseSeconds()) {
            held.end(FADE);
            return;
        }
        if (time < gesture.gatherFromSeconds()) return; // not yet: it shows up later in the wind-up (the Spark's snap)
        if (firstPerson != this.firstPerson) {
            held.end(0f); // the view changed mid-gesture: the gust moves to the other pass
            this.firstPerson = firstPerson;
        }
        if (palm == null) return;
        double x = palm.x(), y = palm.y(), z = palm.z();
        FxInstance fx = held.current();
        if (fx == null) {
            if (held.isActive()) return; // it played out early (FX swapped): don't restart mid-gesture
            fx = held.start(firstPerson ? Fx.firstPersonRuntime() : Fx.runtime(), id, x, y, z);
            if (fx == null) return;
        } else {
            fx.move(x, y, z);
        }
        float from = gesture.gatherFromSeconds();
        FxParams.setFloat(fx, fx.system(), PARAM_CHARGE,
                Math.clamp((time - from) / (gesture.releaseSeconds() - from), 0f, 1f));
        FxParams.setFloat(fx, fx.system(), PARAM_SCALE, scale);
    }

    /** Lets the gathering (and any flame) go at once (the body left the world). */
    public void end() {
        held.end(FADE);
        jet.end(FADE);
        gesture = PlayerGesture.NONE;
    }

    /**
     * {@link #PARAM_SCALE} of the flame in first person: its root is a hand's width from the eye there, where the
     * authored tongues would fill the lower view.
     */
    public static final float FIRST_PERSON_JET_SCALE = 0.7f;

    /** True when {@code gesture} throws flame at some point (the caller then passes where it would blow). */
    public static boolean throwsFlame(PlayerGesture gesture) {
        return gesture == PlayerGesture.CAST_EMBER || gesture == PlayerGesture.CAST_EMBER_HOLD;
    }

    /** True while {@code gesture}, {@code seconds} in, throws flame (from the Ember wind-up's release on). */
    public static boolean flaming(PlayerGesture gesture, float seconds) {
        return gesture == PlayerGesture.CAST_EMBER_HOLD
                || (gesture == PlayerGesture.CAST_EMBER && seconds >= gesture.releaseSeconds());
    }

    private void updateJet(Vector3dc from, Vector3fc dir, float scale) {
        if (!flaming(gesture, time)) {
            jet.end(FADE);
            return;
        }
        if (from == null || dir == null) return;
        FxInstance fx = jet.current();
        if (fx == null) {
            if (jet.isActive()) return; // played out early (FX swapped): don't restart mid-flame
            fx = jet.start(Fx.runtime(), EMBER_JET, from.x(), from.y(), from.z());
            if (fx == null) return;
        } else {
            fx.move(from.x(), from.y(), from.z());
        }
        if (fx.paramIndex(PARAM_DIRECTION) >= 0) fx.setParam(PARAM_DIRECTION, dir.x(), dir.y(), dir.z());
        FxParams.setFloat(fx, fx.system(), PARAM_SCALE, scale);
    }

    /** The FX gathering in the hand during {@code gesture}'s wind-up, or null. */
    static String gatherFx(PlayerGesture gesture) {
        return switch (gesture) {
            case CAST_GUST -> GUST_GATHER;
            case CAST_KINETIC -> KINETIC_GATHER;
            case CAST_ROT -> BLIGHT_GATHER;
            case CAST_SPARK -> SPARK_GATHER;
            case CAST_EMBER -> EMBER_GATHER;
            case CAST_EMBER_HOLD, NONE -> null;
        };
    }

    /** Where {@code gesture}'s gathering sits in the local player's left hand as seen (its gather reach), or null. */
    public static org.joml.Vector3d gatherPoint(com.stonebreak.player.Player player, PlayerGesture gesture,
                                                org.joml.Vector3d dest) {
        return com.stonebreak.rendering.models.entities.BodySockets.leftHand(player, gesture.gatherReach(), ON_PALM,
                PAST_FINGERTIP, dest);
    }

    /** {@link #gatherPoint(com.stonebreak.player.Player, PlayerGesture, org.joml.Vector3d)} on a remote body. */
    public static org.joml.Vector3d gatherPoint(com.stonebreak.mobs.entities.RemotePlayer rp, PlayerGesture gesture,
                                                org.joml.Vector3d dest) {
        return com.stonebreak.rendering.models.entities.BodySockets.leftHand(rp, gesture.gatherReach(), ON_PALM,
                PAST_FINGERTIP, dest);
    }
}
