package com.stonebreak.mobs.bass;

import com.stonebreak.abi.GenerationAbi;
import com.stonebreak.world.World;
import com.stonebreak.world.generation.NativeTerrain;
import com.stonebreak.world.generation.biomes.BiomeType;
import com.stonebreak.world.operations.WorldConfiguration;
import com.stonebreak.world.spawn.SpawnLocator;
import org.joml.Vector3d;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Bass live in the lakes and rivers the world was made with, and nowhere else. */
class FreshWaterTest {

    private static final int BED = 60;

    private Vector3d spotIn(long x, long z) {
        return SpawnLocator.spot(world, (land, out) -> GenerationAbi.sbg_fresh_water_spot(land, x, z, out));
    }

    private final World world = mock(World.class);
    private final NativeTerrain terrain = mock(NativeTerrain.class);
    /** The water is a channel along x: this wide, this deep. */
    private int width = 5;
    private int depth = 3;
    private BiomeType biome = BiomeType.PLAINS;
    private int seaFrom = Integer.MAX_VALUE;
    private int generated = BED + 3;

    @BeforeEach
    void aRiver() {
        when(world.terrain()).thenReturn(terrain);
        when(world.isColumnReady(anyLong(), anyLong())).thenReturn(true);
        when(world.surfaceY(anyLong(), anyLong())).thenReturn((long) BED);
        when(world.getGeneratedWaterLevelAt(anyLong(), anyLong())).thenAnswer(call -> generated);
        when(world.isWaterSourceAt(anyLong(), anyLong(), anyLong())).thenAnswer(call -> {
            long y = call.getArgument(1);
            long z = call.getArgument(2);
            return Math.abs(z) <= width / 2 && y >= BED && y < BED + depth;
        });
        when(terrain.getBiomeAt(anyInt(), anyInt())).thenAnswer(call ->
                (int) call.getArgument(0) >= seaFrom ? BiomeType.OCEAN : biome);
    }

    @Test
    void aRiverHasThem() {
        assertNotNull(spotIn(0, 0));
        assertEquals(BED + 1.5, spotIn(0, 0).y);
        assertNull(spotIn(0, 3), "its bank does not");
    }

    @Test
    void theSeaDoesNot() {
        biome = BiomeType.OCEAN;
        assertNull(spotIn(0, 0));
        biome = BiomeType.ICE_FIELDS;
        assertNull(spotIn(0, 0));
    }

    @Test
    void aRiverMouthDoesNot() {
        seaFrom = 10;
        assertNull(spotIn(0, 0));
        assertNotNull(spotIn(-10, 0));
    }

    @Test
    void waterAPlayerPouredDoesNot() {
        generated = WorldConfiguration.NO_WATER;
        assertNull(spotIn(0, 0));
    }

    @Test
    void shallowsAndDitchesDoNot() {
        depth = 1;
        assertNull(spotIn(0, 0));
        depth = 3;
        width = 1;
        assertNull(spotIn(0, 0));
    }
}
