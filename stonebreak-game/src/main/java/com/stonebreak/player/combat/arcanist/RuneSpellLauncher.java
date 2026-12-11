package com.stonebreak.player.combat.arcanist;

import com.stonebreak.player.Player;
import com.stonebreak.player.animation.PlayerGesture;
import com.stonebreak.player.combat.magic.runes.RuneEffect;

/** Puts a cast runic spell into the world. The seam that keeps the cast path free of networking. */
@FunctionalInterface
public interface RuneSpellLauncher {

    /** Launches {@code effect} from {@code caster}; false when it could not be launched. */
    boolean launch(Player caster, RuneEffect effect);

    /**
     * Launches {@code effect} out of the caster's left hand (a wind-up gesture's release) at {@code hand} (the palm, or
     * a finger gun's fingertip), aimed where the caster aims; a launcher that knows no hands launches it as
     * {@link #launch} does.
     */
    default boolean launchFromHand(Player caster, RuneEffect effect, PlayerGesture.Hand hand) {
        return launch(caster, effect);
    }

    /**
     * One sweep of a channelled {@code cone} (the Ember's flame, the Splash's spray) out of the caster's left palm
     * toward where it aims, striking what it reaches for {@code damage}; false when it could not be sent (a launcher
     * that knows no cones sends none).
     */
    default boolean cone(Player caster, com.stonebreak.player.combat.magic.runes.RuneCone cone, float damage) {
        return false;
    }
}
