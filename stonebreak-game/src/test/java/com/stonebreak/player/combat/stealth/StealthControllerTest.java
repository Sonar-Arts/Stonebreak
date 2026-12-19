package com.stonebreak.player.combat.stealth;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.stonebreak.player.CharacterStats;
import com.stonebreak.player.Player;
import com.stonebreak.player.PlayerConstants;
import com.stonebreak.player.effects.PlayerEffectType;
import com.stonebreak.player.effects.PlayerEffects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A revealed player cannot hide: not go into stealth, nor stay in it. */
class StealthControllerTest {

    private final PlayerEffects effects = new PlayerEffects();
    private final Player player = mock(Player.class);
    private final StealthController stealth = new StealthController();

    @BeforeEach
    void bind() {
        when(player.getEffects()).thenReturn(effects);
        when(player.getCharacterStats()).thenReturn(new CharacterStats(player));
    }

    private void hide() {
        stealth.toggle(player);
        stealth.update(PlayerConstants.STEALTH_ENTRY_DELAY + 0.01f, player);
    }

    @Test
    void revealedItCannotEnterStealthUntilTheMarkWearsOff() {
        effects.apply(PlayerEffectType.REVEALED, 2f, 0f);
        stealth.toggle(player);
        assertFalse(stealth.isEntering());

        effects.tick(2.1f);
        hide();
        assertTrue(stealth.isStealthed());
    }

    @Test
    void beingRevealedBreaksStealthWithTheUsualCooldown() {
        hide();
        assertTrue(stealth.isStealthed());
        effects.apply(PlayerEffectType.REVEALED, 2f, 0f);
        stealth.update(0.05f, player);
        assertFalse(stealth.isStealthed());
        assertTrue(stealth.isReentryCoolingDown());
    }

    @Test
    void beingRevealedCancelsAPendingEntry() {
        stealth.toggle(player);
        assertTrue(stealth.isEntering());
        effects.apply(PlayerEffectType.REVEALED, 2f, 0f);
        stealth.update(0.01f, player);
        assertFalse(stealth.isEntering());
    }
}
