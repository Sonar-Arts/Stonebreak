package com.stonebreak.player.animation;

/**
 * A one-shot arm gesture a player-shaped body plays over whatever else it is doing: its clips play as montages into
 * the player graph's {@link PlayerAnimationSet#CAST_ARM_SLOT} (the body) and {@link PlayerAnimationSet#FP_CAST_ARM_SLOT}
 * (the first-person view), both masked to the left arm. The owner sets it every frame while it lasts; it replicates as
 * one byte of the player state ({@link #wire()}), so every copy of the body starts it on the same rise.
 */
public enum PlayerGesture {

    NONE(null, 0f, 0f),
    /**
     * The Gust cantrip (Wind): the left hand stirs slow circles, palm up, while a gust gathers above it, then throws it
     * forward at {@link #releaseSeconds()} (SB_Player states {@code cast_gust} / {@code fp_cast_gust}).
     */
    CAST_GUST("cast_gust", 0.6f, 0.9f);

    private final String clip;
    private final float releaseSeconds;
    private final float seconds;

    PlayerGesture(String clip, float releaseSeconds, float seconds) {
        this.clip = clip;
        this.releaseSeconds = releaseSeconds;
        this.seconds = seconds;
    }

    /** The body's clip (an SB_Player state), or null for {@link #NONE}. */
    public String bodyClip() {
        return clip;
    }

    /** The first-person view's clip ({@code fp_} + the body clip), or null for {@link #NONE}. */
    public String firstPersonClip() {
        return clip == null ? null : "fp_" + clip;
    }

    /** Seconds from the start to the throw: where the clips release and the spell leaves the hand. */
    public float releaseSeconds() {
        return releaseSeconds;
    }

    /** The whole gesture, seconds (the clips' length): the follow-through ends here. */
    public float seconds() {
        return seconds;
    }

    /** The network form (one byte of the player state). */
    public byte wire() {
        return (byte) ordinal();
    }

    /** The gesture a wire byte names; {@link #NONE} for anything unknown. */
    public static PlayerGesture fromWire(int wire) {
        PlayerGesture[] all = values();
        return wire > 0 && wire < all.length ? all[wire] : NONE;
    }
}
