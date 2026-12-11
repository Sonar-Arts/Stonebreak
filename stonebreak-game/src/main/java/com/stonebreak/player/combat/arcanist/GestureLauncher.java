package com.stonebreak.player.combat.arcanist;

import com.stonebreak.player.Player;
import com.stonebreak.player.animation.PlayerGesture;

/**
 * A cantrip cast with a left-hand {@link PlayerGesture}: the cast path launches into it on the press (paid and
 * committed then) and it plays the gesture out over the following frames - a one-shot wind-up that throws at its
 * release ({@link WindupLauncher}) or a channel that lasts while the cast key is held ({@link FlameChannel}).
 */
interface GestureLauncher extends RuneSpellLauncher {

    /** Advances the gesture (and whatever it launches) by {@code deltaTime} seconds. */
    void tick(float deltaTime, Player caster);

    /** True while the gesture plays or rests after playing: a new launch would be refused. */
    boolean busy();

    /** True while a spell is gathering in the hand (cast but not yet launched): every other cast waits. */
    boolean winding();

    /** The gesture the caster's body plays now ({@link PlayerGesture#NONE} when none). */
    PlayerGesture gesture();

    /** Whether the cantrip's cast key is held down this frame (a channel lasts while it is). */
    default void setHeld(boolean held) {
    }

    /** Drops a gesture in progress (world reload): nothing more launches. */
    void reset();
}
