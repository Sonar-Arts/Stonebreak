package com.stonebreak.rendering.UI.components.hotbar;

import com.stonebreak.player.Player;
import com.stonebreak.player.PlayerConstants;
import com.stonebreak.player.combat.arcanist.ArcanistAbilityController;
import com.stonebreak.player.combat.arcanist.ArcanistHudText;
import com.stonebreak.player.combat.arcanist.ResonanceTracker;
import com.openmason.engine.ui.masonry.MStyle;

/**
 * Arcanist Resonance gauge — header with the current stack count (or "OVERLOADED"), four
 * discrete Resonance pips (all switching to hot gold while Overloaded — the distinct visual
 * indicator), the Speed buff's time left while it is on, the live same-element echo line, and
 * one status line per spell slot once runic spelling is unlocked.
 */
public final class ResonanceGauge implements ClassGauge {

    private static final int PIP_FILLED     = 0xDC9C50E8; // arcane violet
    private static final int PIP_OVERLOADED = 0xDCFFD24A; // hot gold — Overloaded
    private static final int LINE_GAP       = 8;
    private static final int SPEED_COLOR    = 0xFFD8B0FF; // Momentum lilac — the Speed buff line

    @Override
    public String classId() {
        return ArcanistAbilityController.CLASS_ID;
    }

    @Override
    public void draw(GaugePanel panel, Player player) {
        ArcanistAbilityController arcanist = player.getArcanistAbilities();
        ResonanceTracker resonance = arcanist.getResonance();
        int stacks = resonance.getResonanceStacks();
        boolean overloaded = resonance.isOverloaded();

        panel.header(null, ArcanistHudText.resonanceStatus(resonance), GaugePanel.LABEL_GAP);

        int pipFill = overloaded ? PIP_OVERLOADED : PIP_FILLED;
        for (int i = 0; i < PlayerConstants.ARCANIST_RESONANCE_MAX_STACKS; i++) {
            panel.pip(i < stacks, pipFill);
        }

        // The Speed buff sits high in the panel: the slot lines below can run past a short window's bottom edge
        String speed = ArcanistHudText.speedStatus(player.getEffects());
        if (speed != null) {
            panel.line(null, speed, SPEED_COLOR, LINE_GAP);
        }

        String sameSchool = ArcanistHudText.sameSchoolStatus(resonance);
        if (sameSchool != null) {
            panel.line(null, sameSchool, MStyle.TEXT_PRIMARY, LINE_GAP);
        }

        panel.space(GaugePanel.LINE_GAP);
        var stats = player.getCharacterStats();
        // Spell status lines turn gold while Overloaded — the next cast is the empowered one
        int spellColor = overloaded ? MStyle.TEXT_ACCENT : MStyle.TEXT_PRIMARY;
        if (stats.hasAbility(ArcanistAbilityController.RUNIC_SPELLING_KEY)) {
            var pouch = player.getRunePouch();
            for (int i = 0; i < pouch.slotCount(); i++) {
                String key = com.stonebreak.input.GameplayAction.spellSlot(i).defaultKeyName();
                panel.line(null, ArcanistHudText.slotStatus(key, pouch.slot(i), arcanist.getCooldown()),
                        spellColor, GaugePanel.LINE_GAP);
            }
            String cantripKey = com.stonebreak.input.GameplayAction.CAST_CANTRIP.defaultKeyName();
            panel.line(null, ArcanistHudText.cantripStatus(cantripKey, pouch.cantrip(), arcanist.getCooldown()),
                    spellColor, 0f);
        }
    }
}
