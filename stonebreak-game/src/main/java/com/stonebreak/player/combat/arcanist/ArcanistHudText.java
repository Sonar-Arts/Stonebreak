package com.stonebreak.player.combat.arcanist;

import static com.stonebreak.player.PlayerConstants.ARCANIST_RESONANCE_MAX_STACKS;

import com.stonebreak.player.combat.magic.runes.Cantrip;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.player.combat.magic.runes.SpellSlot;
import com.stonebreak.player.combat.magic.MagicSchool;
import com.stonebreak.player.combat.magic.SpellCast;
import com.stonebreak.player.effects.PlayerEffectType;
import com.stonebreak.player.effects.PlayerEffects;

/**
 * Live one-line summaries of the Arcanist's Resonance and spell state for HUD display
 * alongside the Resonance indicator. The static {@code ClassAbility} description
 * (Character Sheet) covers the full mechanics; this is the dynamic counterpart.
 */
public final class ArcanistHudText {

    private ArcanistHudText() {}

    public static String resonanceStatus(ResonanceTracker resonance) {
        if (resonance.isOverloaded()) {
            return "Resonance: OVERLOADED";
        }
        return "Resonance: " + resonance.getResonanceStacks() + "/" + ARCANIST_RESONANCE_MAX_STACKS;
    }

    /**
     * Describes the active same-school discount/penalty, or null when the next cast of
     * any school is unmodified (no repeats yet, or Overloaded).
     */
    public static String sameSchoolStatus(ResonanceTracker resonance) {
        MagicSchool school = resonance.getLastSchoolCast();
        if (school == null || resonance.isOverloaded() || resonance.getSameSchoolCastCount() == 0) {
            return null;
        }
        SpellCast repeat = resonance.preview(school);
        int costOff = Math.round((1f - repeat.manaCostMult()) * 100f);
        int damageOff = Math.round((1f - repeat.damageMult()) * 100f);
        return school.getDisplayName() + " echo: -" + costOff + "% cost, -" + damageOff + "% damage";
    }

    /**
     * One spell slot: its key, spelling and readiness, e.g. "Z Fire+Pr+Ra: ready", "X Wa+Du: 1/2 runes",
     * "V: empty".
     */
    public static String slotStatus(String key, SpellSlot slot, CastCooldown cooldown) {
        if (!slot.hasPattern()) {
            return key + ": empty";
        }
        StringBuilder name = new StringBuilder(slot.pattern().element().displayName());
        for (int i = 1; i < slot.pattern().size(); i++) {
            name.append('+').append(slot.pattern().get(i).glyph());
        }
        if (!slot.isArmed()) {
            return key + " " + name + ": " + slot.filledCount() + "/" + slot.pattern().size() + " runes";
        }
        if (cooldown.active()) {
            return String.format("%s %s: %.1fs", key, name, cooldown.remaining());
        }
        return key + " " + name + ": ready";
    }

    /** The Speed buff line (the Momentum cantrip's), e.g. "Speed: 14s"; null while it is off. */
    public static String speedStatus(PlayerEffects effects) {
        if (!effects.isActive(PlayerEffectType.SPEED)) return null;
        return PlayerEffectType.SPEED.displayName() + ": " + (int) Math.ceil(effects.remaining(PlayerEffectType.SPEED)) + "s";
    }

    /** The cantrip line, e.g. "G Ember (Fire): ready" or "G Splash (Water): 0.3s". */
    public static String cantripStatus(String key, RuneType element, CastCooldown cooldown) {
        String name = key + " " + Cantrip.displayName(element) + " (" + element.displayName() + ")";
        if (cooldown.active()) {
            return String.format("%s: %.1fs", name, cooldown.remaining());
        }
        return name + ": ready";
    }
}
