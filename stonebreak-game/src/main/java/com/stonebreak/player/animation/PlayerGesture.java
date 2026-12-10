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
     * The Gust cantrip (Wind): the left hand, out by the left shoulder, palms the gathering gust (palm up) and stirs slow
     * circles, then pushes it forward at {@link #releaseSeconds()} (SB_Player states {@code cast_gust} /
     * {@code fp_cast_gust}). The palm-up roll is shared between a keyed forearm roll and the wrist (~50/50), so neither
     * joint twists past ~65 degrees.
     */
    CAST_GUST("cast_gust", 0.6f, 0.9f),
    /**
     * The Surge cantrip (Kinetic; Speed buff): the left hand, palm up, opens and lifts while runes are conjured over it, then
     * closes into a fist on them at {@link #releaseSeconds()}, when the buff takes hold (SB_Player states
     * {@code cast_kinetic} / {@code fp_cast_kinetic}, authored in the OM project "Runes and spells").
     */
    CAST_KINETIC("cast_kinetic", 0.75f, 1.0f),
    /**
     * The Rot cantrip (Blight): the left hand rises beside the face, palm turned in, fingers curled around the
     * gathering rot, and strains them slowly (trembling harder) toward a clench; at {@link #releaseSeconds()} the palm
     * turns away and the grip lets go, fingers flung open, as the bolt leaves the hand (SB_Player states
     * {@code cast_rot} / {@code fp_cast_rot}, authored in the OM project "Runes and spells").
     */
    CAST_ROT("cast_rot", 1.1f, 1.4f);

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

    /** Seconds from the start to the release: the spell leaves the hand (or, for a self-buff, takes hold). */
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
