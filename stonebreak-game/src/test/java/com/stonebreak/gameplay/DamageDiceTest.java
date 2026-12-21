package com.stonebreak.gameplay;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DamageDiceTest {

    @Test
    void notationRoundTrips() {
        for (String notation : new String[]{"1d6", "2d4+1", "1d8-1", "5d6+2.5", "6", "0"}) {
            assertEquals(notation, DamageDice.parse(notation).toString());
        }
    }

    @Test
    void nonsenseIsRefused() {
        for (String notation : new String[]{"", "d6", "1d0", "1d", "-3", "sword", "1d6 5", "1d6+", "1d12345"}) {
            assertThrows(IllegalArgumentException.class, () -> DamageDice.parse(notation));
        }
    }

    @Test
    void aCritDoublesTheDiceButNotTheBonus() {
        DamageDice dice = DamageDice.parse("1d8+1");
        assertEquals(9f, dice.max(false));
        assertEquals(17f, dice.max(true));
        assertEquals(6f, DamageDice.flat(6f).max(true), "no dice, nothing to double");
    }

    @Test
    void rollsCoverExactlyTheirRange() {
        DamageDice dice = DamageDice.parse("1d8+1");
        Random random = new Random(1);
        float lowest = Float.MAX_VALUE, highest = 0f, lowestCrit = Float.MAX_VALUE, highestCrit = 0f;
        for (int i = 0; i < 5000; i++) {
            float hit = dice.roll(false, random), crit = dice.roll(true, random);
            lowest = Math.min(lowest, hit);
            highest = Math.max(highest, hit);
            lowestCrit = Math.min(lowestCrit, crit);
            highestCrit = Math.max(highestCrit, crit);
        }
        assertEquals(2f, lowest);
        assertEquals(9f, highest);
        assertEquals(3f, lowestCrit);
        assertEquals(17f, highestCrit);
    }

    @Test
    void computedDamageRollsTheFewestBiggestDiceNearIt() {
        assertEquals("2d12", DamageDice.near(13f).toString(), "a base rune spell");
        assertEquals("3d12", DamageDice.near(19.5f).toString(), "with Power, or Overloaded");
        assertEquals("2d10", DamageDice.near(11.7f).toString(), "weakened by Resonance");
        assertEquals("2d8", DamageDice.near(9.75f).toString(), "one of several bolts");
        assertEquals("1d12", DamageDice.near(6.5f).toString());
        assertEquals("1d8", DamageDice.near(4.5f).toString(), "a cantrip's bolt");
        assertEquals("1d6", DamageDice.near(3.5f).toString(), "a cantrip's sweep");
        assertEquals("0", DamageDice.near(0f).toString(), "nothing stays nothing");
    }

    @Test
    void howeverWeakADieIsRolled() {
        for (float average : new float[]{0.1f, 0.6f, 1.3f, 2.5f}) {
            assertEquals("1d4", DamageDice.near(average).toString());
        }
        for (float average = 2.5f; average < 200f; average += 0.1f) {
            DamageDice dice = DamageDice.near(average);
            assertEquals(average, dice.average(), 0.5f * dice.count() + 0.01f, dice.toString());
        }
    }
}
