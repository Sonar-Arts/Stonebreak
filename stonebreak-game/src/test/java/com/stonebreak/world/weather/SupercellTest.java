package com.stonebreak.world.weather;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Supercells called up by command: how they are placed, kept and written down. */
class SupercellTest {

    private static final WeatherZone EVERYTHING_NEAR = new WeatherZone(500, -300, 2500, WeatherMode.CLEAR);

    @Test
    void oneIsCalledUpGrownAndNear() {
        Supercell storm = Supercell.near(500, -300, 10_000, 7L);
        assertTrue(storm.born() < 10_000 && !storm.isOver(10_000));
        assertTrue(storm.isIn(EVERYTHING_NEAR, 10_000));
        assertFalse(storm.isIn(new WeatherZone(500, -300, 500, WeatherMode.CLEAR), 10_000), "not on top of the player");
        assertTrue(storm.isOver(storm.born() + Supercell.LIFE_SECONDS));
    }

    @Test
    void theyComeBackFromTheSaveAndBadEntriesDoNot() {
        List<Supercell> storms = List.of(Supercell.near(0, 0, 5_000, -3L), Supercell.near(9_000.5, -40, 6_000, 11L));
        assertEquals(storms, Supercell.parseAll(Supercell.formatAll(storms)));
        assertEquals(List.of(), Supercell.parseAll(null));
        assertEquals(1, Supercell.parseAll("1,2,3;x,1,2,3;4,5,6,7").size());
    }

    @Test
    void theStateKeepsAFewAndForgetsTheRest() {
        WeatherState state = new WeatherState(10_000, WeatherMode.AUTO);
        state.summon(new Supercell(10_000 - Supercell.LIFE_SECONDS, 0, 0, 1L));
        for (long seed = 2; seed < 3 + WeatherState.MAX_SUPERCELLS; seed++) state.summon(Supercell.near(500, -300, 10_000, seed));
        assertEquals(WeatherState.MAX_SUPERCELLS, state.supercells().size());
        assertEquals(3L, state.supercells().getFirst().seed(), "the oldest goes first");
    }
}
