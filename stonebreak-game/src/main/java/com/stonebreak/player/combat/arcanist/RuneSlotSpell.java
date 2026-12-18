package com.stonebreak.player.combat.arcanist;

import com.stonebreak.player.Player;
import com.stonebreak.player.combat.magic.AbilitySpell;
import com.stonebreak.player.combat.magic.MagicSchool;
import com.stonebreak.player.combat.magic.SpellCast;
import com.stonebreak.player.combat.magic.runes.RuneCast;
import com.stonebreak.player.combat.magic.runes.RunePouch;
import com.stonebreak.player.combat.magic.runes.SpellSlot;

/**
 * One spell slot seen as an {@link AbilitySpell}, so it goes through the Arcanist's single cast
 * path. Its school is its element's pseudo-school; its base cost is the sum of its runes. It can
 * only be cast while armed (every rune inscribed) and off the shared cooldown. Casting launches
 * the spell and consumes the slot's runes; the spelling stays for re-arming. A spell with a held step is then kept
 * going by {@link HeldCast}.
 */
final class RuneSlotSpell implements AbilitySpell {

    private final RunePouch pouch;
    private final int index;
    private final CastCooldown cooldown;
    private final RuneSpellLauncher launcher;
    private final HeldCast held;
    private final int castId;

    RuneSlotSpell(RunePouch pouch, int index, CastCooldown cooldown, RuneSpellLauncher launcher, HeldCast held,
                  int castId) {
        this.pouch = pouch;
        this.index = index;
        this.cooldown = cooldown;
        this.launcher = launcher;
        this.held = held;
        this.castId = castId;
    }

    private SpellSlot slot() {
        return pouch.slot(index);
    }

    @Override
    public MagicSchool getMagicSchool() {
        return slot().pattern().element().school();
    }

    @Override
    public float getBaseManaCost() {
        return slot().pattern().baseManaCost();
    }

    /** True whenever the slot cannot be cast now: not armed, or the shared cooldown runs. */
    @Override
    public boolean isActive() {
        return !slot().isArmed() || cooldown.active();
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
        RuneCast spell = RuneCast.of(castId, slot().pattern(), cast, intelligence);
        if (!launcher.cast(player, spell)) {
            return false;
        }
        held.begin(index, spell);
        pouch.consume(index);
        cooldown.start();
        return true;
    }

    @Override
    public void update(float deltaTime, Player player) {
        // The shared cooldown is ticked once by the controller.
    }

    @Override
    public void reset() {
        // Slots are saved state; only the shared cooldown resets (by the controller).
    }
}
