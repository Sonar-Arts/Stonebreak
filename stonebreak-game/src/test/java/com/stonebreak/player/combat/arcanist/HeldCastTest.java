package com.stonebreak.player.combat.arcanist;

import com.stonebreak.player.CharacterStats;
import com.stonebreak.player.Player;
import com.stonebreak.player.animation.PlayerGesture;
import com.stonebreak.player.combat.ManaController;
import com.stonebreak.player.combat.magic.SpellCast;
import com.stonebreak.player.combat.magic.runes.RuneCast;
import com.stonebreak.player.combat.magic.runes.RuneEffect;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.player.combat.magic.runes.SpellPattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static com.stonebreak.player.combat.magic.runes.RuneType.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Holding a spell slot's key: what it casts again, what it costs, and when it lets go. */
class HeldCastTest {

    private static final class Recorder implements RuneSpellLauncher {
        int volleys;
        int letGo;
        boolean areaOut;

        @Override
        public boolean launch(Player caster, RuneEffect effect) {
            return true;
        }

        @Override
        public boolean cast(Player caster, RuneCast cast) {
            volleys++;
            return true;
        }

        @Override
        public void hold(Player caster, int castId, boolean holding) {
            if (!holding) letGo++;
        }

        @Override
        public boolean heldAreaOut(Player caster, int castId) {
            return areaOut;
        }
    }

    private final Recorder world = new Recorder();
    private final HeldCast held = new HeldCast(world);
    private final ManaController mana = new ManaController(50f, 0f);
    private final Player caster = mock(Player.class);

    @BeforeEach
    void caster() {
        CharacterStats stats = mock(CharacterStats.class);
        when(stats.getIntelligence()).thenReturn(10);
        when(caster.getCharacterStats()).thenReturn(stats);
        when(caster.getManaController()).thenReturn(mana);
    }

    private void begin(RuneType... runes) {
        held.begin(0, RuneCast.of(1, SpellPattern.of(runes), SpellCast.BASE, 10));
    }

    private void run(float seconds) {
        for (float t = 0; t < seconds - 1e-4f; t += 0.05f) held.tick(0.05f, caster);
    }

    @Test
    void aSpellWithNothingToHoldIsNotHeld() {
        begin(FIRE, PROJECTILE, DURATION);
        assertFalse(held.active());
    }

    @Test
    void firesAgainWhileHeldDrainingMana() {
        begin(FIRE, DURATION, PROJECTILE);
        run(2.05f);
        assertEquals(4, world.volleys, "one every half second, besides the press's own");
        assertEquals(50f - 11f * 0.6f * 2.05f, mana.getMana(), 0.2f);
        held.setHeld(1, false);
        assertTrue(held.active(), "another slot's key");
        held.setHeld(0, false);
        run(0.05f);
        assertFalse(held.active());
        assertEquals(1, world.letGo);
    }

    @Test
    void asecondDurationFiresTwiceAsFast() {
        begin(FIRE, DURATION, DURATION, PROJECTILE);
        run(2.05f);
        assertEquals(8, world.volleys);
    }

    @Test
    void runningDryLetsItGo() {
        begin(FIRE, DURATION, RADIUS);
        mana.trySpend(48f);
        run(1f);
        assertFalse(held.active());
        assertEquals(1, world.letGo);
        assertEquals(0, world.volleys, "an area is put down once");
    }

    @Test
    void aLaterHeldStepDrainsOnlyOnceItsAreaIsOut() {
        begin(FIRE, PROJECTILE, ELECTRICITY, DURATION, RADIUS);
        run(0.5f);
        assertTrue(held.active());
        assertEquals(50f, mana.getMana(), 1e-4, "the bolt still flies");
        world.areaOut = true;
        run(1f);
        assertEquals(50f - 19f * 0.6f, mana.getMana(), 0.2f);
        world.areaOut = false;
        run(0.1f);
        assertFalse(held.active(), "the area is gone");
    }

    @Test
    void aHeldStepThatNeverAppearsIsGivenUp() {
        begin(FIRE, PROJECTILE, ELECTRICITY, DURATION, RADIUS);
        run(5f);
        assertFalse(held.active());
        assertEquals(50f, mana.getMana(), 1e-4);
    }

    @Test
    void aStreamHoldsTheArmOut() {
        begin(WIND, DURATION);
        assertEquals(PlayerGesture.STREAM_WIND_HOLD, held.gesture());
        begin(FIRE, DURATION);
        assertEquals(PlayerGesture.CAST_EMBER_HOLD, held.gesture());
        begin(FIRE, DURATION, PROJECTILE);
        assertEquals(PlayerGesture.NONE, held.gesture());
    }
}
