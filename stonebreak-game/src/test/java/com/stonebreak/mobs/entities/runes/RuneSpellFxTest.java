package com.stonebreak.mobs.entities.runes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.openmason.engine.rendering.particles.FxSystem;
import com.stonebreak.fx.FxLibrary;
import com.stonebreak.fx.FxParams;
import com.stonebreak.fx.FxRuntime;
import com.stonebreak.fx.sbfx.ShippedFx;
import com.stonebreak.player.combat.magic.runes.RuneType;
import org.junit.jupiter.api.Test;

import java.util.List;

/** Every element ships every kind of rune FX, with the parameters {@link RuneSpellFx} drives. */
class RuneSpellFxTest {

    private static final FxLibrary LIBRARY = loadShipped();

    private static FxLibrary loadShipped() {
        ShippedFx.LoadResult result = ShippedFx.load(ShippedFx.discover());
        assertEquals(List.of(), result.failures(), "every shipped .sbfx loads");
        return new FxLibrary(result.documents());
    }

    @Test
    void everyElementShipsEveryKindWithItsParameters() {
        for (RuneType element : RuneType.values()) {
            if (!element.isElement()) continue;
            for (RuneSpellFx.Kind kind : RuneSpellFx.Kind.values()) {
                String id = RuneSpellFx.id(element, kind);
                FxSystem system = LIBRARY.find(id);
                assertNotNull(system, id + " is shipped");
                assertNotNull(FxParams.find(system, FxRuntime.PARAM_DENSITY), id + " follows the density setting");
                switch (kind) {
                    case TRAIL -> assertNotNull(FxParams.find(system, "direction"), id + " takes the bolt's back");
                    case BURST, ZONE -> {
                        assertNotNull(FxParams.find(system, RuneSpellFx.PARAM_RADIUS), id + " is sized by radius");
                        assertNotNull(FxParams.find(system, FxRuntime.PARAM_INTENSITY), id + " scales with power");
                    }
                    case CAST, MOTE ->
                            assertNotNull(FxParams.find(system, FxRuntime.PARAM_INTENSITY), id + " scales with power");
                }
                boolean sounds = kind == RuneSpellFx.Kind.CAST || kind == RuneSpellFx.Kind.BURST
                        || kind == RuneSpellFx.Kind.ZONE;
                assertEquals(sounds, !system.sounds().sounds().isEmpty(), id + " embeds its Dynamics sound");
            }
        }
    }

    @Test
    void biggerAreasGetMoreMotesUpToTheCap() {
        int small = RuneSpellFx.moteCount(1f, RuneSpellFx.BURST_MOTES_PER_AREA, RuneSpellFx.MAX_BURST_MOTES);
        int mid = RuneSpellFx.moteCount(4.5f, RuneSpellFx.BURST_MOTES_PER_AREA, RuneSpellFx.MAX_BURST_MOTES);
        int huge = RuneSpellFx.moteCount(40f, RuneSpellFx.BURST_MOTES_PER_AREA, RuneSpellFx.MAX_BURST_MOTES);
        assertTrue(small >= 2 && small < mid, small + " < " + mid);
        assertEquals(RuneSpellFx.MAX_BURST_MOTES, huge);
    }

    @Test
    void anArcIsDrawnAllTheWayWithMoreSparksTheLongerItIsUpToTheCap() {
        assertEquals(2, RuneSpellFx.arcMotes(0));
        double reach = com.stonebreak.player.PlayerConstants.RUNE_ELECTRIC_CHAIN_RANGE;
        int full = RuneSpellFx.arcMotes(reach);
        assertTrue(reach / full <= RuneSpellFx.ARC_SPACING, "no gaps at a full jump: " + full);
        assertEquals(RuneSpellFx.MAX_ARC_MOTES, RuneSpellFx.arcMotes(1e6));
    }

    @Test
    void intensityIsTheHitAgainstABaseSpellClamped() {
        assertEquals(1f, RuneSpellFx.intensity(com.stonebreak.player.PlayerConstants.RUNE_BASE_DAMAGE), 1e-6f);
        assertEquals(RuneSpellFx.MIN_INTENSITY, RuneSpellFx.intensity(0f), 1e-6f);
        assertEquals(RuneSpellFx.MAX_INTENSITY, RuneSpellFx.intensity(1e6f), 1e-6f);
    }
}
