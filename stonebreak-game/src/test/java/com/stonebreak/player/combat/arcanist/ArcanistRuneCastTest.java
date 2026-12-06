package com.stonebreak.player.combat.arcanist;

import com.stonebreak.core.Game;
import com.stonebreak.player.CharacterStats;
import com.stonebreak.player.Player;
import com.stonebreak.player.combat.magic.MagicSchool;
import com.stonebreak.player.combat.magic.runes.InscriptionGate;
import com.stonebreak.player.combat.magic.runes.RuneCounts;
import com.stonebreak.player.combat.magic.runes.RuneEffect;
import com.stonebreak.player.combat.magic.runes.RuneOrigin;
import com.stonebreak.player.combat.magic.runes.RunePouchSnapshot;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.player.combat.magic.runes.SpellPattern;
import com.stonebreak.world.World;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

/**
 * The Arcanist's cast path with a fake launcher: an unarmed slot spends nothing; an armed slot pays
 * mana, launches, spends its runes, keeps its spelling and feeds Resonance; a failed launch refunds.
 */
class ArcanistRuneCastTest {

    private final List<RuneEffect> launched = new ArrayList<>();

    private void withArcanist(boolean unlocked, Consumer<Player> body) {
        World world = mock(World.class);
        try (MockedStatic<Game> globals = mockStatic(Game.class)) {
            globals.when(Game::getInstance).thenReturn(mock(Game.class));
            globals.when(Game::getWorld).thenReturn(world);
            Player player = new Player(world);
            CharacterStats cs = player.getCharacterStats();
            cs.restore(null, List.of(), Map.of(), Map.of(), Set.of(), 5, 0, 0,
                    new int[]{10, 10, 10, 10, 10, 10}, 0, 1, 0);
            cs.selectClass(ArcanistAbilityController.CLASS_ID);
            if (unlocked) {
                assertTrue(cs.addRank("arcanist:p0:0"), cs.lockReason("arcanist:p0:0"));
            }
            player.getRunePouch().restore(RunePouchSnapshot.EMPTY.withFresh(
                    RuneCounts.of(RuneType.FIRE, RuneType.PROJECTILE)));
            player.getRunePouch().redesign(0, SpellPattern.of(RuneType.FIRE, RuneType.PROJECTILE));
            body.accept(player);
        }
    }

    private static void arm(Player p) {
        p.getRunePouch().inscribe(0, RuneType.FIRE, RuneOrigin.FRESH, InscriptionGate.DROP);
        p.getRunePouch().inscribe(0, RuneType.PROJECTILE, RuneOrigin.FRESH, InscriptionGate.DROP);
    }

    @Test
    void anUnarmedSlotCastsNothingAndSpendsNothing() {
        withArcanist(true, p -> {
            ArcanistAbilityController arcanist = new ArcanistAbilityController((caster, e) -> launched.add(e));
            float mana = p.getManaController().getMana();
            assertFalse(arcanist.tryCastSlot(p, 0));
            assertFalse(arcanist.tryCastSlot(p, 3), "a slot with no spelling");
            assertFalse(arcanist.tryCastSlot(p, 9), "no such slot");
            assertEquals(mana, p.getManaController().getMana());
            assertTrue(launched.isEmpty());
            assertNull(arcanist.getResonance().getLastSchoolCast());
        });
    }

    @Test
    void anArmedSlotPaysLaunchesAndKeepsItsSpelling() {
        withArcanist(true, p -> {
            arm(p);
            ArcanistAbilityController arcanist = new ArcanistAbilityController((caster, e) -> launched.add(e));
            float mana = p.getManaController().getMana();
            assertTrue(mana >= 8f, "a fresh Arcanist can pay for Fire + Projectile");

            assertTrue(arcanist.tryCastSlot(p, 0));
            assertEquals(1, launched.size());
            assertTrue(launched.get(0).isBolt());
            assertEquals(RuneType.FIRE, launched.get(0).element());
            assertEquals(mana - 8f, p.getManaController().getMana(), 1e-4, "5 + 3 at INT 10");
            assertFalse(p.getRunePouch().slot(0).isArmed(), "the runes were spent");
            assertEquals(SpellPattern.of(RuneType.FIRE, RuneType.PROJECTILE), p.getRunePouch().slot(0).pattern());
            assertEquals(MagicSchool.FIRE, arcanist.getResonance().getLastSchoolCast());
            assertTrue(arcanist.getCooldown().active(), "a short cooldown follows each cast");
        });
    }

    @Test
    void aFailedLaunchRefundsAndKeepsTheRunes() {
        withArcanist(true, p -> {
            arm(p);
            ArcanistAbilityController arcanist = new ArcanistAbilityController((caster, e) -> false);
            float mana = p.getManaController().getMana();
            assertFalse(arcanist.tryCastSlot(p, 0));
            assertEquals(mana, p.getManaController().getMana(), 1e-4);
            assertTrue(p.getRunePouch().slot(0).isArmed());
            assertNull(arcanist.getResonance().getLastSchoolCast());
        });
    }

    @Test
    void withoutRunicSpellingNothingIsCast() {
        withArcanist(false, p -> {
            arm(p);
            ArcanistAbilityController arcanist = new ArcanistAbilityController((caster, e) -> launched.add(e));
            assertFalse(arcanist.tryCastSlot(p, 0));
            assertTrue(p.getRunePouch().slot(0).isArmed());
            assertTrue(launched.isEmpty());
        });
    }
}
