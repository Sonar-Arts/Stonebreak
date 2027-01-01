package com.stonebreak.world.generation.diffusion.biomes;

import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.world.generation.biomes.BiomeType;

import com.stonebreak.world.generation.diffusion.TerrainTile;
import com.stonebreak.world.operations.WorldConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the vanilla-Minecraft biome id -> Stonebreak {@link BiomeType} table
 * (plan.md Phase 4), including the sea-keyed beach override (beaches only beside
 * true-ocean columns; lakes and rivers keep their land biome) and unknown-id fallback.
 */
class DiffusionBiomeMapperTest {

    private static final int SEA_LEVEL = WorldConfiguration.SEA_LEVEL;
    private static final int WELL_ABOVE_SHORE = SEA_LEVEL + 50;
    private static final int NO_WATER = TerrainTile.NO_WATER;

    /** With the beach of the first height curve: 8 blocks. */
    private static BiomeType map(int id, int height, int sea) {
        return BiomeType.values()[TerrainModelAbi.sbg_tile_biome(id, height, sea, BeachRule.LEGACY.bandBlocks())];
    }

    /** As the rules see it: land one block above the sea has sand beside such a column. */
    private static boolean isOceanId(short id) {
        short[] heights = {SEA_LEVEL - 9, SEA_LEVEL + 1}, biomes = {id, 1}, water = {SEA_LEVEL, TerrainTile.NO_WATER};
        TerrainTile tile = new TerrainTile(0, 0, 0, 0, 1, 2, 2, 1, heights, biomes, water);
        return new BiomeManager((x, z) -> tile).getBiome(0, 1) == BiomeType.BEACH;
    }

    @Test
    void mapsCoreLandIds() {
        assertEquals(BiomeType.PLAINS, map(1, WELL_ABOVE_SHORE, NO_WATER));
        assertEquals(BiomeType.SNOWY_PLAINS, map(3, WELL_ABOVE_SHORE, NO_WATER));
        assertEquals(BiomeType.DESERT, map(5, WELL_ABOVE_SHORE, NO_WATER));
        assertEquals(BiomeType.RED_SAND_DESERT, map(205, WELL_ABOVE_SHORE, NO_WATER)); // red_desert
        assertEquals(BiomeType.SHADE, map(206, WELL_ABOVE_SHORE, NO_WATER));   // shade
        assertEquals(BiomeType.TAIGA, map(15, WELL_ABOVE_SHORE, NO_WATER));
        assertEquals(BiomeType.PLAINS, map(17, WELL_ABOVE_SHORE, NO_WATER));   // savanna
        assertEquals(BiomeType.STONY_PEAKS, map(19, WELL_ABOVE_SHORE, NO_WATER));
        assertEquals(BiomeType.BADLANDS, map(26, WELL_ABOVE_SHORE, NO_WATER));
        assertEquals(BiomeType.MEADOW, map(29, WELL_ABOVE_SHORE, NO_WATER));
        assertEquals(BiomeType.SWAMP, map(6, WELL_ABOVE_SHORE, NO_WATER));    // swamp
        assertEquals(BiomeType.TUNDRA, map(31, WELL_ABOVE_SHORE, NO_WATER));
        assertEquals(BiomeType.ICE_FIELDS, map(33, WELL_ABOVE_SHORE, NO_WATER));
        assertEquals(BiomeType.STONY_PEAKS, map(35, WELL_ABOVE_SHORE, NO_WATER));
    }

    @Test
    void mapsSparseAndAliasVariantsToTheirBaseBiome() {
        assertEquals(BiomeType.PLAINS, map(8, WELL_ABOVE_SHORE, NO_WATER));   // forest
        assertEquals(BiomeType.PLAINS, map(23, WELL_ABOVE_SHORE, NO_WATER));  // jungle
        assertEquals(BiomeType.MEADOW, map(108, WELL_ABOVE_SHORE, NO_WATER)); // forest_sparse
        assertEquals(BiomeType.TAIGA, map(16, WELL_ABOVE_SHORE, NO_WATER));   // snowy_taiga
        assertEquals(BiomeType.MEADOW, map(115, WELL_ABOVE_SHORE, NO_WATER));       // taiga_sparse: snow-free
        assertEquals(BiomeType.SNOWY_PLAINS, map(116, WELL_ABOVE_SHORE, NO_WATER)); // snowy_taiga_sparse
        assertEquals(BiomeType.ICE_FIELDS, map(32, WELL_ABOVE_SHORE, NO_WATER));    // snowy_slopes
    }

    @Test
    void oceanIdsMapToOceanNotBeach() {
        // Ocean columns are submerged, so a real caller's nearbySeaLevel is SEA_LEVEL here too. Oceans are
        // their own biome (gravel sea floor): mapping them to BEACH painted every sea as a giant beach.
        assertEquals(BiomeType.OCEAN, map(41, SEA_LEVEL - 20, SEA_LEVEL)); // warm_ocean
        assertEquals(BiomeType.OCEAN, map(44, SEA_LEVEL - 20, SEA_LEVEL)); // ocean
        assertEquals(BiomeType.OCEAN, map(46, SEA_LEVEL - 20, SEA_LEVEL)); // cold_ocean
        assertEquals(BiomeType.ICE_FIELDS, map(48, SEA_LEVEL - 20, SEA_LEVEL)); // frozen_ocean
    }

    @Test
    void beachEligibleLandBiomesNearShoreBecomeBeach() {
        assertEquals(BiomeType.BEACH, map(1, SEA_LEVEL, SEA_LEVEL));     // plains, at sea level, sea nearby
        assertEquals(BiomeType.BEACH, map(5, SEA_LEVEL + 2, SEA_LEVEL)); // desert, just above
        assertEquals(BiomeType.BEACH, map(206, SEA_LEVEL + 2, SEA_LEVEL)); // shade, just above
        assertEquals(BiomeType.PLAINS, map(1, SEA_LEVEL + 8, SEA_LEVEL)); // just outside the band
        assertEquals(BiomeType.PLAINS, map(1, SEA_LEVEL - 1, SEA_LEVEL)); // below sea level, not "near shore land"
    }

    @Test
    void noNearbyWaterMeansNoShoreOverrideRegardlessOfHeight() {
        // A dry column sitting at the old global sea-level band, far from any actual water
        // (e.g. a high plateau that happens to cross y=320), must not turn into a beach.
        assertEquals(BiomeType.PLAINS, map(1, SEA_LEVEL, NO_WATER));
        assertEquals(BiomeType.DESERT, map(5, SEA_LEVEL + 2, NO_WATER));
    }

    @Test
    void inlandWaterAboveSeaLevelNeverMakesABeach() {
        int riverLevel = SEA_LEVEL + 12;
        assertEquals(BiomeType.PLAINS, map(1, riverLevel, riverLevel));
        assertEquals(BiomeType.PLAINS, map(1, riverLevel + 3, riverLevel));
    }

    @Test
    void onlyTheClassifiersOceanIdsCountAsSea() {
        for (short id : new short[] {41, 44, 46, 48}) {
            assertTrue(isOceanId(id), "ocean id " + id);
        }
        for (short id : new short[] {1, 5, 6, 8, 15, 29, 205, 206}) {
            assertFalse(isOceanId(id), "land id " + id);
        }
    }

    @Test
    void beachIneligibleBiomesAreUnaffectedByShoreHeight() {
        assertEquals(BiomeType.STONY_PEAKS, map(35, SEA_LEVEL, SEA_LEVEL));
        assertEquals(BiomeType.BADLANDS, map(26, SEA_LEVEL, SEA_LEVEL));
        assertEquals(BiomeType.ICE_FIELDS, map(33, SEA_LEVEL, SEA_LEVEL));
        assertEquals(BiomeType.TAIGA, map(15, SEA_LEVEL, SEA_LEVEL));
        assertEquals(BiomeType.SNOWY_PLAINS, map(3, SEA_LEVEL, SEA_LEVEL));
        assertEquals(BiomeType.TUNDRA, map(31, SEA_LEVEL, SEA_LEVEL));
    }

    @Test
    void unrecognizedIdFailsSoftToPlains() {
        assertEquals(BiomeType.PLAINS, map(9999, WELL_ABOVE_SHORE, NO_WATER));
    }
}
