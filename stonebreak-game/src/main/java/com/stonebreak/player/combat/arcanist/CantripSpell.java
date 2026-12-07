package com.stonebreak.player.combat.arcanist;

import com.stonebreak.player.Player;
import com.stonebreak.player.combat.magic.AbilitySpell;
import com.stonebreak.player.combat.magic.MagicSchool;
import com.stonebreak.player.combat.magic.SpellCast;
import com.stonebreak.player.combat.magic.runes.Cantrip;
import com.stonebreak.player.combat.magic.runes.RuneEffectCompiler;
import com.stonebreak.player.combat.magic.runes.RuneType;

/**
 * The chosen cantrip seen as an {@link AbilitySpell}, so it goes through the Arcanist's single
 * cast path (mana, Resonance, the shared cooldown). Unlike {@link RuneSlotSpell} it needs no
 * runes and spends none: it can be cast whenever the shared cooldown is over.
 */
final class CantripSpell implements AbilitySpell {

    private final RuneType element;
    private final CastCooldown cooldown;
    private final RuneSpellLauncher launcher;

    CantripSpell(RuneType element, CastCooldown cooldown, RuneSpellLauncher launcher) {
        this.element = element;
        this.cooldown = cooldown;
        this.launcher = launcher;
    }

    @Override
    public MagicSchool getMagicSchool() {
        return element.school();
    }

    @Override
    public float getBaseManaCost() {
        return Cantrip.baseManaCost();
    }

    /** True while the shared cooldown runs; a cantrip is never short of runes. */
    @Override
    public boolean isActive() {
        return cooldown.active();
    }

    @Override
    public boolean isOnCooldown() {
        return cooldown.active();
    }

    @Override
    public float getCooldownRemaining() {
        return cooldown.remaining();
    }

    @Override
    public boolean tryActivate(Player player, SpellCast cast) {
        if (isActive()) return false;
        int intelligence = player.getCharacterStats().getIntelligence();
        if (!launcher.launch(player, RuneEffectCompiler.compileCantrip(element, cast, intelligence))) {
            return false;
        }
        cooldown.start();
        return true;
    }

    @Override
    public void update(float deltaTime, Player player) {
        // The shared cooldown is ticked once by the controller.
    }

    @Override
    public void reset() {
        // Nothing of its own: the chosen element is saved state, the cooldown the controller's.
    }
}
