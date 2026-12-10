package com.stonebreak.player.combat.arcanist;

import com.stonebreak.player.Player;
import com.stonebreak.player.animation.PlayerGesture;
import com.stonebreak.player.combat.magic.runes.RuneEffect;

/**
 * Launches a spell at the end of its caster's wind-up {@link PlayerGesture}: the cast is paid and committed on the
 * press (the cast path never sees the delay), the body plays the gesture, and the spell leaves the hand at the
 * gesture's release ({@link RuneSpellLauncher#launchFromHand}). One gesture at a time: a second launch is refused
 * until the first gesture has played out and rested {@link #REST_SECONDS}, so every copy of the body (a remote
 * player's sees it through state packets) sees it end before the next one starts it again.
 */
final class WindupLauncher implements RuneSpellLauncher {

    /** Seconds after a gesture ends before the next may start (several player-state packets carry the end). */
    static final float REST_SECONDS = 0.15f;

    private final RuneSpellLauncher inner;
    private final PlayerGesture gesture;
    private RuneEffect pending;
    /** Seconds into the gesture (and its rest after); negative once both are over. */
    private float elapsed = -1f;

    WindupLauncher(RuneSpellLauncher inner, PlayerGesture gesture) {
        this.inner = inner;
        this.gesture = gesture;
    }

    /** Starts the wind-up of {@code effect}; false while the last gesture still plays or rests. */
    @Override
    public boolean launch(Player caster, RuneEffect effect) {
        if (elapsed >= 0f) return false;
        pending = effect;
        elapsed = 0f;
        return true;
    }

    /** Advances the gesture; at its release the spell leaves the caster's hand. */
    void tick(float deltaTime, Player caster) {
        if (elapsed < 0f) return;
        if (Float.isFinite(deltaTime) && deltaTime > 0f) elapsed += deltaTime;
        if (pending != null && elapsed >= gesture.releaseSeconds()) {
            RuneEffect effect = pending;
            pending = null;
            inner.launchFromHand(caster, effect, gesture.hand());
        }
        if (elapsed >= gesture.seconds() + REST_SECONDS) elapsed = -1f;
    }

    /** True while the gesture plays or rests after playing: a new launch would be refused. */
    boolean busy() {
        return elapsed >= 0f;
    }

    /** True while a spell is gathering in the hand (cast but not yet launched). */
    boolean winding() {
        return pending != null;
    }

    /** The gesture the caster's body plays now ({@link PlayerGesture#NONE} when none). */
    PlayerGesture gesture() {
        return elapsed >= 0f && elapsed < gesture.seconds() ? gesture : PlayerGesture.NONE;
    }

    /** Drops a wind-up in progress (world reload): nothing launches. */
    void reset() {
        pending = null;
        elapsed = -1f;
    }
}
