package com.stonebreak.mobs.entities.runes;

import com.openmason.engine.rendering.particles.FxInstance;
import com.stonebreak.fx.Fx;
import com.stonebreak.fx.FxParams;
import com.stonebreak.fx.HeldFx;
import com.stonebreak.player.animation.PlayerGesture;
import org.joml.Vector3dc;

/**
 * What a body's cast gesture shows in its hand while it winds up: the Gust cantrip's gust gathering on the open
 * left palm ({@value #GUST_GATHER}), the Surge cantrip's (Kinetic) runes conjured there ({@value #KINETIC_GATHER}), or the Rot
 * cantrip's (Blight) murk held in the curling fingers ({@value #BLIGHT_GATHER}), grown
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
    private static final float FADE = 0.12f;

    private final HeldFx held = new HeldFx();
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
        if (current == null) current = PlayerGesture.NONE;
        if (current != gesture) {
            held.end(FADE);
            gesture = current;
            time = 0f;
        } else if (Float.isFinite(deltaTime) && deltaTime > 0f) {
            time += deltaTime;
        }
        String id = gatherFx(gesture);
        if (id == null || time >= gesture.releaseSeconds()) {
            held.end(FADE);
            return;
        }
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
        FxParams.setFloat(fx, fx.system(), PARAM_CHARGE, Math.clamp(time / gesture.releaseSeconds(), 0f, 1f));
        FxParams.setFloat(fx, fx.system(), PARAM_SCALE, scale);
    }

    /** Lets the gathering go at once (the body left the world). */
    public void end() {
        held.end(FADE);
        gesture = PlayerGesture.NONE;
    }

    /** The FX gathering in the hand during {@code gesture}'s wind-up, or null. */
    static String gatherFx(PlayerGesture gesture) {
        return switch (gesture) {
            case CAST_GUST -> GUST_GATHER;
            case CAST_KINETIC -> KINETIC_GATHER;
            case CAST_ROT -> BLIGHT_GATHER;
            case NONE -> null;
        };
    }
}
