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
 * sparks crackling by the palm from the snap on ({@value #SPARK_GATHER}), or the Splash cantrip's (Water) rune, dropping
 * from above into the open palm ({@value #SPLASH_GATHER}), grown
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
    /**
     * The Splash cantrip's (Water) rune: a spinning water sigil round a churning orb, shedding drips. It drops from
     * {@link #DROP_HEIGHT} above the open palm and lands in it ({@link PlayerGesture#landSeconds()}), then rides in
     * the fist until the spray (shipped {@code SB_Rune_Water_Gather.sbfx}).
     */
    public static final String SPLASH_GATHER = "stonebreak:rune_water_gather";
    /**
     * The Splash cantrip's spray: a widening cone of water out of the open palm along the aim, from the wind-up's
     * release for as long as the caster holds it ({@link PlayerGesture#CAST_SPLASH_HOLD}); shipped
     * {@code SB_Rune_Water_Spray.sbfx}, aimed by its {@value #PARAM_DIRECTION} parameter.
     */
    public static final String SPLASH_SPRAY = "stonebreak:rune_water_spray";
    /**
     * How far above the palm a dropping rune appears, blocks (world up): it falls from there, slowing, and lands in
     * the palm (in first person it enters near the top of the view).
     */
    static final double DROP_HEIGHT = 0.4;
    /**
     * The Glint cantrip's (Luminosity) light rune climbing the caster's arm: a shimmering sigil carried up a
     * counter-clockwise helix from the shoulder to the index fingertip through the finger circles
     * ({@link PlayerGesture#CLIMB_START_SECONDS} to {@link PlayerGesture#CLIMB_END_SECONDS}), then held on the
     * fingertip until the orb leaves it (shipped {@code SB_Rune_Luminosity_Climb.sbfx}).
     */
    public static final String LIGHT_CLIMB = "stonebreak:rune_luminosity_climb";
    /** Turns the light rune makes round the arm on its way up. */
    static final double CLIMB_TURNS = 3.0;
    /** How far off the arm's line the light rune circles at the shoulder, blocks (none at the fingertip). */
    static final double CLIMB_RADIUS = 0.075;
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
    /** The cone (flame or spray): separate from the gathering, it lives across the wind-up's switch into the hold. */
    private final HeldFx jet = new HeldFx();
    /** The FX the cone plays ({@link #EMBER_JET} or {@link #SPLASH_SPRAY}), or null when none has started. */
    private String jetId;
    /** The Glint cantrip's light rune on the arm: separate from the gathering, it rides the arm, not the palm. */
    private final HeldFx climb = new HeldFx();
    private boolean climbFirstPerson;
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
     * {@link #update(float, PlayerGesture, Vector3dc, float, boolean)}, plus the cone of a channelled gesture (the
     * Ember's flame, the Splash's spray) leaving {@code coneFrom} along {@code coneDir} (unit; either null = not known
     * this frame: the cone stays where it was). The cone plays in the world FX even in first person: it reaches far
     * past the hand, whose drawn copy hides its root.
     */
    public void update(float deltaTime, PlayerGesture current, Vector3dc palm, float scale, boolean firstPerson,
                       Vector3dc coneFrom, Vector3fc coneDir) {
        update(deltaTime, current, palm, scale, firstPerson, coneFrom, coneDir, null);
    }

    /**
     * {@link #update(float, PlayerGesture, Vector3dc, float, boolean, Vector3dc, Vector3fc)}, plus the body's left
     * {@code arm} this frame (null = not known: what climbs it waits), up which the Glint cantrip's light rune climbs.
     */
    public void update(float deltaTime, PlayerGesture current, Vector3dc palm, float scale, boolean firstPerson,
                       Vector3dc coneFrom, Vector3fc coneDir,
                       com.stonebreak.rendering.models.entities.BodySockets.LeftArm arm) {
        if (current == null) current = PlayerGesture.NONE;
        if (current != gesture) {
            held.end(FADE);
            gesture = current;
            time = 0f;
        } else if (Float.isFinite(deltaTime) && deltaTime > 0f) {
            time += deltaTime;
        }
        updateJet(coneFrom, coneDir, firstPerson ? FIRST_PERSON_JET_SCALE : 1f);
        updateClimb(arm, scale, firstPerson);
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
        climb.end(FADE);
        gesture = PlayerGesture.NONE;
    }

    /**
     * {@link #PARAM_SCALE} of the flame in first person: its root is a hand's width from the eye there, where the
     * authored tongues would fill the lower view.
     */
    public static final float FIRST_PERSON_JET_SCALE = 0.7f;

    /**
     * True when {@code gesture} throws a cone (flame or spray) at some point (the caller then passes where it would
     * blow).
     */
    public static boolean throwsCone(PlayerGesture gesture) {
        return gesture != null && gesture.cone() != null;
    }

    /**
     * True while {@code gesture}, {@code seconds} in, throws its cone (from the wind-up's release on, all through the
     * hold).
     */
    public static boolean coneRunning(PlayerGesture gesture, float seconds) {
        return throwsCone(gesture) && (gesture.loops() || seconds >= gesture.releaseSeconds());
    }

    /** The FX of {@code gesture}'s cone, or null. */
    static String coneFx(PlayerGesture gesture) {
        if (!throwsCone(gesture)) return null;
        return switch (gesture.cone()) {
            case FLAME -> EMBER_JET;
            case SPRAY -> SPLASH_SPRAY;
            // No stream FX of their own yet: a bolt's trail, launched the way the stream blows.
            case ARCS, GALE, FORCE, RAYS, MIASMA ->
                    RuneSpellFx.id(gesture.cone().element(), RuneSpellFx.Kind.TRAIL);
        };
    }

    private void updateJet(Vector3dc from, Vector3fc dir, float scale) {
        String id = coneRunning(gesture, time) ? coneFx(gesture) : null;
        if (id == null || !id.equals(jetId)) {
            jet.end(FADE);
            jetId = null;
            if (id == null) return;
        }
        if (from == null || dir == null) return;
        FxInstance fx = jet.current();
        if (fx == null) {
            if (jet.isActive() && id.equals(jetId)) return; // played out early (FX swapped): don't restart mid-cone
            fx = jet.start(Fx.runtime(), id, from.x(), from.y(), from.z());
            if (fx == null) return;
            jetId = id;
        } else {
            fx.move(from.x(), from.y(), from.z());
        }
        if (fx.paramIndex(PARAM_DIRECTION) >= 0) fx.setParam(PARAM_DIRECTION, dir.x(), dir.y(), dir.z());
        FxParams.setFloat(fx, fx.system(), PARAM_SCALE, scale);
    }

    /**
     * The Glint cantrip's light rune: up the arm through the finger circles, then on the fingertip until the orb
     * leaves it at the release.
     */
    private void updateClimb(com.stonebreak.rendering.models.entities.BodySockets.LeftArm arm, float scale,
                             boolean firstPerson) {
        if (gesture != PlayerGesture.CAST_LIGHT || time < PlayerGesture.CLIMB_START_SECONDS
                || time >= gesture.releaseSeconds()) {
            climb.end(FADE);
            return;
        }
        if (firstPerson != climbFirstPerson) {
            climb.end(0f); // the view changed mid-climb: the rune moves to the other pass
            climbFirstPerson = firstPerson;
        }
        if (arm == null) return;
        float s = Math.clamp((time - PlayerGesture.CLIMB_START_SECONDS)
                / (PlayerGesture.CLIMB_END_SECONDS - PlayerGesture.CLIMB_START_SECONDS), 0f, 1f);
        org.joml.Vector3d p = climbPoint(arm, s * s * (3f - 2f * s), new org.joml.Vector3d());
        FxInstance fx = climb.current();
        if (fx == null) {
            if (climb.isActive()) return; // it played out early (FX swapped): don't restart mid-climb
            fx = climb.start(firstPerson ? Fx.firstPersonRuntime() : Fx.runtime(), LIGHT_CLIMB, p.x, p.y, p.z);
            if (fx == null) return;
        } else {
            fx.move(p.x, p.y, p.z);
        }
        FxParams.setFloat(fx, fx.system(), PARAM_SCALE, scale);
    }

    /**
     * Where the light rune is {@code s} (0..1) of the way up {@code arm}: along the line shoulder, elbow, wrist,
     * fingertip by length, circling it {@value #CLIMB_TURNS} times counter-clockwise as seen looking down the arm
     * toward the hand, on a circle that narrows from {@value #CLIMB_RADIUS} at the shoulder to nothing at the tip.
     */
    static org.joml.Vector3d climbPoint(com.stonebreak.rendering.models.entities.BodySockets.LeftArm arm, double s,
                                        org.joml.Vector3d dest) {
        org.joml.Vector3dc[] joints = {arm.shoulder(), arm.elbow(), arm.wrist(), arm.tip()};
        double total = 0;
        double[] lengths = new double[joints.length - 1];
        for (int i = 0; i < lengths.length; i++) {
            lengths[i] = joints[i].distance(joints[i + 1]);
            total += lengths[i];
        }
        double along = Math.clamp(s, 0.0, 1.0) * total;
        int seg = 0;
        while (seg < lengths.length - 1 && along > lengths[seg]) {
            along -= lengths[seg];
            seg++;
        }
        org.joml.Vector3d dir = new org.joml.Vector3d(joints[seg + 1]).sub(joints[seg]);
        double len = dir.length();
        if (len < 1e-6) return dest.set(joints[seg + 1]);
        dir.div(len);
        dest.set(joints[seg]).fma(Math.min(along, len), dir);
        // Off-line axes: world up squared off the bone (any perpendicular for a vertical bone), then the
        // counter-clockwise quarter turn about the bone as seen looking along it (a turn about -dir).
        org.joml.Vector3d a = new org.joml.Vector3d(0, 1, 0).fma(-dir.y, dir);
        if (a.lengthSquared() < 1e-6) a.set(1, 0, 0).fma(-dir.x, dir);
        a.normalize();
        org.joml.Vector3d b = new org.joml.Vector3d(dir).negate().cross(a);
        double angle = CLIMB_TURNS * 2 * Math.PI * s;
        double r = CLIMB_RADIUS * (1.0 - s);
        return dest.fma(r * Math.cos(angle), a).fma(r * Math.sin(angle), b);
    }

    /** The FX gathering in the hand during {@code gesture}'s wind-up, or null. */
    static String gatherFx(PlayerGesture gesture) {
        return switch (gesture) {
            case CAST_GUST -> GUST_GATHER;
            case CAST_KINETIC -> KINETIC_GATHER;
            case CAST_ROT -> BLIGHT_GATHER;
            case CAST_SPARK -> SPARK_GATHER;
            case CAST_EMBER -> EMBER_GATHER;
            case CAST_SPLASH -> SPLASH_GATHER;
            case CAST_EMBER_HOLD, CAST_SPLASH_HOLD, STREAM_ELECTRICITY_HOLD, STREAM_WIND_HOLD, STREAM_KINETIC_HOLD,
                 STREAM_LUMINOSITY_HOLD, STREAM_BLIGHT_HOLD, CAST_LIGHT, NONE -> null; // the light rune climbs the arm instead
        };
    }

    /**
     * Where {@code gesture}'s gathering sits on the local player as seen: in the left hand (its gather reach), or, for
     * a rune dropping into the palm, above it on its way down; null when not known.
     */
    public org.joml.Vector3d gatherPoint(com.stonebreak.player.Player player, PlayerGesture gesture,
                                         org.joml.Vector3d dest) {
        return dropped(gesture, com.stonebreak.rendering.models.entities.BodySockets.leftHand(player,
                gesture.gatherReach(), ON_PALM, PAST_FINGERTIP, dest));
    }

    /** {@link #gatherPoint(com.stonebreak.player.Player, PlayerGesture, org.joml.Vector3d)} on a remote body. */
    public org.joml.Vector3d gatherPoint(com.stonebreak.mobs.entities.RemotePlayer rp, PlayerGesture gesture,
                                         org.joml.Vector3d dest) {
        return dropped(gesture, com.stonebreak.rendering.models.entities.BodySockets.leftHand(rp,
                gesture.gatherReach(), ON_PALM, PAST_FINGERTIP, dest));
    }

    /** {@code hand} raised by how high {@code g}'s dropping rune still is this frame (unchanged after the landing). */
    private org.joml.Vector3d dropped(PlayerGesture g, org.joml.Vector3d hand) {
        float seconds = g == gesture ? time : 0f; // a new gesture's clock restarts this frame
        return hand == null ? null : hand.add(0, dropHeight(g, seconds), 0);
    }

    /**
     * How far above the palm {@code g}'s rune is {@code seconds} in: {@link #DROP_HEIGHT} when it appears
     * ({@link PlayerGesture#gatherFromSeconds()}), easing down to rest in the palm at
     * {@link PlayerGesture#landSeconds()}; 0 for a gesture whose spell gathers in the hand.
     */
    static double dropHeight(PlayerGesture g, float seconds) {
        float land = g.landSeconds(), from = g.gatherFromSeconds();
        if (land <= from) return 0.0;
        double left = 1.0 - Math.clamp((seconds - from) / (land - from), 0f, 1f);
        return DROP_HEIGHT * left * left;
    }
}
