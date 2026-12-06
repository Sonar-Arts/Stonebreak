package com.stonebreak.player.combat.arcanist;

import com.stonebreak.player.Player;
import com.stonebreak.player.combat.magic.runes.RuneEffect;

/** Puts a cast runic spell into the world. The seam that keeps the cast path free of networking. */
@FunctionalInterface
public interface RuneSpellLauncher {

    /** Launches {@code effect} from {@code caster}; false when it could not be launched. */
    boolean launch(Player caster, RuneEffect effect);
}
