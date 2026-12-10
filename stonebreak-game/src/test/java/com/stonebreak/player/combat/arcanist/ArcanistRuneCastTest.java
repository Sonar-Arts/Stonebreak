package com.stonebreak.player.combat.arcanist;

import com.stonebreak.core.Game;
import com.stonebreak.player.CharacterStats;
import com.stonebreak.player.Player;
import com.stonebreak.player.PlayerConstants;
import com.stonebreak.player.animation.PlayerGesture;
import com.stonebreak.player.combat.magic.MagicSchool;
import com.stonebreak.player.combat.magic.runes.RuneCounts;
import com.stonebreak.player.combat.magic.runes.RuneEffect;
import com.stonebreak.player.combat.magic.runes.RunePouchSnapshot;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.player.combat.magic.runes.SpellPattern;
import com.stonebreak.player.effects.PlayerEffectType;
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
 * A cantrip pays mana alone: it casts with an empty pouch and never touches the runes.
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
            player.getRunePouch().restore(RunePouchSnapshot.EMPTY);
            player.getRunePouch().redesign(0, SpellPattern.of(RuneType.FIRE, RuneType.PROJECTILE));
            body.accept(player);
        }
    }

    /** Gives the pouch the runes slot 0's spelling needs; the slot fills itself. */
    private static void arm(Player p) {
        p.getRunePouch().restore(p.getRunePouch().snapshot().withFresh(
                RuneCounts.of(RuneType.FIRE, RuneType.PROJECTILE)));
        assertTrue(p.getRunePouch().slot(0).isArmed());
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

    @Test
    void aCantripCastsWithNoRunesAndPaysOnlyMana() {
        withArcanist(true, p -> {
            assertTrue(p.getRunePouch().chooseCantrip(RuneType.WATER));
            RunePouchSnapshot before = p.getRunePouch().snapshot();
            ArcanistAbilityController arcanist = new ArcanistAbilityController((caster, e) -> launched.add(e));
            float mana = p.getManaController().getMana();

            assertTrue(arcanist.tryCastCantrip(p), "no runes needed");
            assertEquals(1, launched.size());
            RuneEffect e = launched.get(0);
            assertEquals(RuneType.WATER, e.element());
            assertTrue(e.isBolt());
            assertEquals(0f, e.radius(), "single target");
            assertFalse(e.leavesZone());
            assertEquals(mana - 4f, p.getManaController().getMana(), 1e-4, "4 mana at INT 10");
            assertEquals(before, p.getRunePouch().snapshot(), "the pouch is untouched");
            assertEquals(MagicSchool.WATER, arcanist.getResonance().getLastSchoolCast());

            assertFalse(arcanist.tryCastCantrip(p), "the shared cooldown runs");
            assertFalse(arcanist.tryCastSlot(p, 0), "and blocks the slots too");
            assertEquals(1, launched.size());
        });
    }

    @Test
    void gustWindsUpInTheHandThenFlies() {
        withArcanist(true, p -> {
            arm(p);
            assertTrue(p.getRunePouch().chooseCantrip(RuneType.WIND));
            ArcanistAbilityController arcanist = new ArcanistAbilityController((caster, e) -> launched.add(e));
            float mana = p.getManaController().getMana();
            float release = PlayerGesture.CAST_GUST.releaseSeconds();

            assertTrue(arcanist.tryCastCantrip(p));
            assertEquals(mana - 4f, p.getManaController().getMana(), 1e-4, "paid on the press");
            assertEquals(PlayerGesture.CAST_GUST, arcanist.gesture());
            assertTrue(launched.isEmpty(), "the gust gathers in the hand first");

            arcanist.update(release * 0.9f, p);
            assertTrue(launched.isEmpty());
            assertFalse(arcanist.tryCastSlot(p, 0), "nothing else casts while the gust gathers");
            assertTrue(p.getRunePouch().slot(0).isArmed());

            arcanist.update(release * 0.2f, p);
            assertEquals(1, launched.size(), "thrown at the release");
            assertEquals(RuneType.WIND, launched.get(0).element());
            assertEquals(PlayerGesture.CAST_GUST, arcanist.gesture(), "the follow-through still plays");

            arcanist.getCooldown().reset();
            float before = p.getManaController().getMana();
            assertFalse(arcanist.tryCastCantrip(p), "no second gust until the first gesture has ended");
            assertEquals(before, p.getManaController().getMana(), 1e-4, "refunded");
            assertTrue(arcanist.tryCastSlot(p, 0), "other spells may cast in the follow-through");

            arcanist.update(PlayerGesture.CAST_GUST.seconds(), p);
            assertEquals(PlayerGesture.NONE, arcanist.gesture());
            assertTrue(arcanist.tryCastCantrip(p));
            assertEquals(PlayerGesture.CAST_GUST, arcanist.gesture(), "the next gust starts its gesture afresh");
        });
    }

    @Test
    void rotStrainsInTheGripThenFliesOnTheRelease() {
        withArcanist(true, p -> {
            assertTrue(p.getRunePouch().chooseCantrip(RuneType.BLIGHT));
            ArcanistAbilityController arcanist = new ArcanistAbilityController((caster, e) -> launched.add(e));
            float release = PlayerGesture.CAST_ROT.releaseSeconds();

            assertTrue(arcanist.tryCastCantrip(p));
            assertEquals(PlayerGesture.CAST_ROT, arcanist.gesture());
            arcanist.update(release * 0.95f, p);
            assertTrue(launched.isEmpty(), "the rot strains in the grip first");
            arcanist.update(release * 0.1f, p);
            assertEquals(1, launched.size(), "let go at the release");
            assertEquals(RuneType.BLIGHT, launched.get(0).element());
            assertEquals(PlayerGesture.CAST_ROT, arcanist.gesture(), "the follow-through still plays");
        });
    }

    @Test
    void sparkSnapsThenFiresOffTheFingerGun() {
        withArcanist(true, p -> {
            assertTrue(p.getRunePouch().chooseCantrip(RuneType.ELECTRICITY));
            List<PlayerGesture.Hand> hands = new ArrayList<>();
            ArcanistAbilityController arcanist = new ArcanistAbilityController(new RuneSpellLauncher() {
                @Override
                public boolean launch(Player caster, RuneEffect e) {
                    return launched.add(e);
                }

                @Override
                public boolean launchFromHand(Player caster, RuneEffect e, PlayerGesture.Hand hand) {
                    hands.add(hand);
                    return launched.add(e);
                }
            });
            float release = PlayerGesture.CAST_SPARK.releaseSeconds();

            assertTrue(arcanist.tryCastCantrip(p));
            assertEquals(PlayerGesture.CAST_SPARK, arcanist.gesture());
            arcanist.update(release * 0.95f, p);
            assertTrue(launched.isEmpty(), "the snap comes first");
            arcanist.update(release * 0.1f, p);
            assertEquals(1, launched.size(), "fired as the finger gun points");
            assertEquals(RuneType.ELECTRICITY, launched.get(0).element());
            assertEquals(List.of(PlayerGesture.Hand.INDEX_TIP), hands, "off the fingertip, not the palm");
            assertEquals(PlayerGesture.CAST_SPARK, arcanist.gesture(), "the point is held after the shot");
        });
    }

    @Test
    void surgeClosesTheFistOnItsRunesForSpeed() {
        withArcanist(true, p -> {
            assertTrue(p.getRunePouch().chooseCantrip(RuneType.KINETIC));
            ArcanistAbilityController arcanist = new ArcanistAbilityController((caster, e) -> launched.add(e));
            float mana = p.getManaController().getMana();
            float release = PlayerGesture.CAST_KINETIC.releaseSeconds();

            assertTrue(arcanist.tryCastCantrip(p));
            assertEquals(mana - 4f, p.getManaController().getMana(), 1e-4, "paid on the press");
            assertEquals(PlayerGesture.CAST_KINETIC, arcanist.gesture());
            assertFalse(p.getEffects().isActive(PlayerEffectType.SPEED), "not before the fist closes");

            arcanist.update(release * 0.9f, p);
            assertFalse(p.getEffects().isActive(PlayerEffectType.SPEED));
            arcanist.update(release * 0.2f, p);
            assertTrue(p.getEffects().isActive(PlayerEffectType.SPEED), "Speed when the fist closes");
            assertEquals(PlayerConstants.RUNE_KINETIC_SPEED_SECONDS, p.getEffects().remaining(PlayerEffectType.SPEED),
                    1e-4);
            assertEquals(1f + PlayerConstants.RUNE_KINETIC_SPEED_BONUS, p.getEffects().movementMultiplier(), 1e-4);
            assertTrue(launched.isEmpty(), "nothing flies: the buff is the spell");
            assertEquals(MagicSchool.KINETIC, arcanist.getResonance().getLastSchoolCast());

            arcanist.getCooldown().reset();
            assertTrue(p.getRunePouch().chooseCantrip(RuneType.WIND));
            assertFalse(arcanist.tryCastCantrip(p), "one arm: no gust while the fist still holds");

            p.getEffects().tick(PlayerConstants.RUNE_KINETIC_SPEED_SECONDS);
            assertFalse(p.getEffects().isActive(PlayerEffectType.SPEED), "it lasts 20 s");
            assertEquals(1f, p.getEffects().movementMultiplier());
        });
    }

    @Test
    void aCantripIsWeakerThanASpellAndNeedsRunicSpelling() {
        withArcanist(false, p -> {
            ArcanistAbilityController arcanist = new ArcanistAbilityController((caster, e) -> launched.add(e));
            assertFalse(arcanist.tryCastCantrip(p));
            assertTrue(launched.isEmpty());
        });
        withArcanist(true, p -> {
            arm(p);
            ArcanistAbilityController arcanist = new ArcanistAbilityController((caster, e) -> launched.add(e));
            assertTrue(arcanist.tryCastSlot(p, 0));
            arcanist.getCooldown().reset();
            assertTrue(arcanist.tryCastCantrip(p));
            assertTrue(launched.get(1).damage() < launched.get(0).damage() / 2f);
            assertTrue(launched.get(1).range() < launched.get(0).range());
        });
    }
}
