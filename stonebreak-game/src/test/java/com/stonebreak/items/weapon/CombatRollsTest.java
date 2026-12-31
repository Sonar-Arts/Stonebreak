package com.stonebreak.items.weapon;

import com.stonebreak.gameplay.DamageDice;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CombatRollsTest {

    /** Whose turn it is does not matter here. */
    private static final Random DICE = new Random(1);
    private static final DamageDice SWORD = DamageDice.parse("1d6");

    @AfterEach
    void restoreDice() {
        FixedRolls.restore();
    }

    @Test
    void aboutOneAttackInTenCrits() {
        CombatRolls.useRandom(new Random(7));
        int crits = 0;
        for (int i = 0; i < 20_000; i++) {
            if (CombatRolls.attack(DICE, SWORD).crit()) crits++;
        }
        assertEquals(CombatRolls.CRIT_CHANCE, crits / 20_000f, 0.01f);
    }

    @Test
    void aFullBonusMakesTheCritCertain() {
        FixedRolls.install(4, false);
        assertFalse(CombatRolls.attack(DICE, SWORD).crit());
        DamageRoll sure = CombatRolls.attack(DICE, SWORD, 1f);
        assertTrue(sure.crit());
        assertEquals(8f, sure.amount());
    }

    @Test
    void ticksRollButNeverCrit() {
        FixedRolls.install(6, true);
        assertEquals(new DamageRoll(12f + 3f, false), CombatRolls.tick(DICE, 13f, 3));
        assertEquals(new DamageRoll(24f + 3f, true), CombatRolls.spell(DICE, 13f, 3), "a crit doubles the dice, not the bonus");
    }

    @Test
    void aWeakTickRollsOneToFour() {
        CombatRolls.useRandom(new Random(3));
        java.util.Set<Float> seen = new java.util.TreeSet<>();
        for (int i = 0; i < 200; i++) seen.add(CombatRolls.tick(DICE, 0.6f, 0).amount());
        assertEquals(java.util.Set.of(1f, 2f, 3f, 4f), seen);
    }

    @Test
    void aSaveIsAD20PlusTheModifierAgainstTheDc() {
        FixedRolls.install(9, false);
        assertFalse(CombatRolls.save(DICE, 10, 0));
        assertTrue(CombatRolls.save(DICE, 10, 1));
        CombatRolls.useRandom(new Random(5));
        int saves = 0;
        for (int i = 0; i < 20_000; i++) if (CombatRolls.save(DICE, 10, 1)) saves++;
        assertEquals(0.6f, saves / 20_000f, 0.015f, "a goblin against INT 10");
    }

    @Test
    void aSavedRollIsHalvedDownButNeverToNothing() {
        assertEquals(new DamageRoll(6f, true, true), new DamageRoll(13f, true).halved());
        assertEquals(new DamageRoll(1f, false, true), DamageRoll.plain(1f).halved());
    }
}
