package com.stonebreak.player.combat.arcanist;

import static com.stonebreak.player.PlayerConstants.RUNE_KINETIC_SPEED_BONUS;
import static com.stonebreak.player.PlayerConstants.RUNE_KINETIC_SPEED_SECONDS;

import com.stonebreak.player.Player;
import com.stonebreak.player.combat.magic.runes.RuneEffect;
import com.stonebreak.player.effects.PlayerEffectType;

/**
 * The Surge cantrip's (Kinetic) "launch": nothing leaves the hand. The runes the caster conjured are closed in the fist, and
 * the caster gains {@link PlayerEffectType#SPEED} ({@value com.stonebreak.player.PlayerConstants#RUNE_KINETIC_SPEED_SECONDS}
 * s). The compiled effect's damage and reach mean nothing to a self-buff and are ignored. Recasting refreshes the time.
 */
final class SpeedBuffLauncher implements RuneSpellLauncher {

    @Override
    public boolean launch(Player caster, RuneEffect effect) {
        caster.getEffects().apply(PlayerEffectType.SPEED, RUNE_KINETIC_SPEED_SECONDS, RUNE_KINETIC_SPEED_BONUS);
        return true;
    }
}
