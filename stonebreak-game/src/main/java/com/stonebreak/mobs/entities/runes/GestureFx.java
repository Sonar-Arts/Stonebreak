package com.stonebreak.mobs.entities.runes;

import com.openmason.engine.rendering.particles.FxInstance;
import com.stonebreak.fx.FxParams;
import com.stonebreak.fx.HeldFx;
import com.stonebreak.player.animation.PlayerGesture;
import org.joml.Vector3dc;

/**
 * What a body's cast gesture shows in its hand while it winds up: the Gust cantrip's gust gathering above the open
 * left palm ({@value #GUST_GATHER}), grown by its {@value #PARAM_CHARGE} parameter as the wind-up nears the throw and
 * let go (fading) at the release, when the bolt itself takes over. One per body (the local player, each remote
 * player); client-only, main thread, a no-op while FX are off.
 */
public final class GestureFx {

    /** The gathering gust: a whirl and wind streaks over the palm (shipped {@code SB_Rune_Wind_Gather.sbfx}). */
    public static final String GUST_GATHER = "stonebreak:rune_wind_gather";
    /** Float parameter: 0 at the start of the wind-up, 1 at the throw. */
    public static final String PARAM_CHARGE = "charge";
    /** Float parameter: the gust's size multiplier (1 as authored). */
    public static final String PARAM_SCALE = "scale";
    /**
     * {@link #PARAM_SCALE} for the first-person view: the palm is a hand's width from the eye there, where the
     * authored gust (sized to read on a body seen from a few blocks) filled the view.
     */
    public static final float FIRST_PERSON_SCALE = 0.5f;
    /** The gust sits this far above the palm, blocks (the palm faces up through the wind-up). */
    static final double ABOVE_PALM = 0.08;
    private static final float FADE = 0.12f;

    private final HeldFx held = new HeldFx();
    private PlayerGesture gesture = PlayerGesture.NONE;
    private float time;

    /**
     * One frame of the body's {@code current} gesture with its left palm at {@code palm} (null = not known this frame:
     * the gust waits where it is, or starts once the palm is known), drawn at {@code scale} of its authored size.
     */
    public void update(float deltaTime, PlayerGesture current, Vector3dc palm, float scale) {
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
        if (palm == null) return;
        double x = palm.x(), y = palm.y() + ABOVE_PALM, z = palm.z();
        FxInstance fx = held.current();
        if (fx == null) {
            if (held.isActive()) return; // it played out early (FX swapped): don't restart mid-gesture
            fx = held.start(id, x, y, z);
            if (fx == null) return;
        } else {
            fx.move(x, y, z);
        }
        FxParams.setFloat(fx, fx.system(), PARAM_CHARGE, Math.clamp(time / gesture.releaseSeconds(), 0f, 1f));
        FxParams.setFloat(fx, fx.system(), PARAM_SCALE, scale);
    }

    /**
     * Moves a first-person palm point to where its gust shows ({@code palm} is changed): over the fingertips, a little
     * toward the eye. The first-person hand is drawn over the world and turns its back to the eye as it stirs, so a
     * gust at the palm would hide behind the knuckles.
     */
    public static void towardViewer(org.joml.Vector3d palm, org.joml.Vector3dc eye) {
        palm.lerp(eye, FIRST_PERSON_TOWARD_EYE).add(0, FIRST_PERSON_RISE, 0);
    }

    /** How far toward the eye {@link #towardViewer} moves the first-person gust (a fraction of the way). */
    static final double FIRST_PERSON_TOWARD_EYE = 0.2;
    /** How far {@link #towardViewer} lifts the first-person gust, blocks (past the fingertips). */
    static final double FIRST_PERSON_RISE = 0.07;

    /** Lets the gathering go at once (the body left the world). */
    public void end() {
        held.end(FADE);
        gesture = PlayerGesture.NONE;
    }

    /** The FX gathering in the hand during {@code gesture}'s wind-up, or null. */
    static String gatherFx(PlayerGesture gesture) {
        return gesture == PlayerGesture.CAST_GUST ? GUST_GATHER : null;
    }
}
