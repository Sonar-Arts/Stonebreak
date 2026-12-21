package com.stonebreak.ui.hotbar.core;

/**
 * What the HUD shows a player held in a Dire Vulture's talons, as a function of time: the talons
 * swaying with the wing beats, and per refused attempt a decaying shake and a message. Pure timing: the
 * refusals are counted by {@link com.stonebreak.player.combat.ConstrainedGuard}, the document
 * draws the result.
 */
public final class ConstrainedCue {

    /** Seconds a refusal shakes the hotbar and jolts the talons. */
    static final double SHAKE_SECONDS = 0.35;
    /** Full swings per shake. */
    static final double SHAKE_SWINGS = 3.5;
    /** Seconds the message shows, the last {@link #MESSAGE_FADE} of them fading. */
    static final double MESSAGE_SECONDS = 1.5;
    static final double MESSAGE_FADE = 0.3;
    /** Seconds of one wing beat, which the talons sway with. */
    static final double BEAT_SECONDS = 0.9;

    /**
     * One frame of the cue.
     *
     * @param held    the player is held: slots dimmed, the status icon up
     * @param talons  the talons reach into view (first person only)
     * @param shake   -1..1, the hotbar's sideways offset (0 when still)
     * @param sway    -1..1, the talons' slow swing
     * @param message 0..1, the refusal message's opacity
     */
    public record State(boolean held, boolean talons, float shake, float sway, float message) {
        public static final State FREE = new State(false, false, 0f, 0f, 0f);
    }

    /** Values are rounded to this, so a value that barely moves is not republished. */
    private static final float STEP = 1f / 128f;

    private boolean wasHeld;
    private int lastRefusals;
    private double heldAt;
    private double refusedAt;

    /**
     * The cue at {@code now} (seconds, any origin).
     *
     * @param refusals    attempts refused so far; each rise starts the shake and the message over
     * @param firstPerson the camera is in the player's head
     * @param motion      false under reduced motion: no shake and no sway, the message still shows
     */
    public State at(double now, boolean held, int refusals, boolean firstPerson, boolean motion) {
        if (!held) {
            wasHeld = false;
            return State.FREE;
        }
        if (!wasHeld) {
            wasHeld = true;
            heldAt = now;
            refusedAt = Double.NEGATIVE_INFINITY;
            lastRefusals = refusals;
        } else if (refusals != lastRefusals) {
            lastRefusals = refusals;
            refusedAt = now;
        }
        double since = now - refusedAt;
        return new State(true, firstPerson, motion ? shake(since) : 0f,
                motion ? step(Math.sin((now - heldAt) / BEAT_SECONDS * 2 * Math.PI)) : 0f, message(since));
    }

    /** A sideways swing that starts at once and dies away over {@link #SHAKE_SECONDS}. */
    static float shake(double since) {
        if (since < 0 || since >= SHAKE_SECONDS) {
            return 0f;
        }
        double left = 1 - since / SHAKE_SECONDS;
        return step(left * left * Math.cos(since / SHAKE_SECONDS * SHAKE_SWINGS * 2 * Math.PI));
    }

    /** Fully opaque, then faded out by {@link #MESSAGE_SECONDS}. */
    static float message(double since) {
        if (since < 0 || since >= MESSAGE_SECONDS) {
            return 0f;
        }
        return step(Math.min(1, (MESSAGE_SECONDS - since) / MESSAGE_FADE));
    }

    private static float step(double v) {
        return Math.round(v / STEP) * STEP;
    }
}
