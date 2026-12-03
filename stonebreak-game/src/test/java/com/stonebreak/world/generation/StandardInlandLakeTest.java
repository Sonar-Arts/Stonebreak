package com.stonebreak.world.generation;

import com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset;
import com.stonebreak.world.generation.biomes.BiomeType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Standard shape 3: sea vs lake is decided by connectivity to the open sea (native hydro lattice), not by the continent
 * field alone. Regression (2026-12-02): a snowy-taiga lake ~km inland at land weight 0.9988 - just under the pointwise
 * lake rule's 0.999 - was called sea pointwise, seeded the sea mask and flooded the whole lake as OCEAN.
 */
class StandardInlandLakeTest {

    private static final long SEED = -3335344765056051413L;

    @Test
    void anInlandPitOfTheCoastalBandIsALakeNotTheSea() {
        assumeTrue(NativeTerrain.isAvailable(), "libstonebreak_worldgen not built");
        try (NativeTerrain terrain = NativeTerrain.create(SEED, TerrainGeneratorType.STANDARD,
                TerrainScalePreset.ONE_TO_FOUR, null)) {
            assumeTrue(terrain.standardShape() == StandardShapeVersion.V3, "shape 3 only");
            int[][] lake = {{-63152, -100195}, {-63112, -100187}, {-63152, -100171}, {-63208, -100259}};
            for (int[] p : lake) {
                NativeCubeGenerator.ColumnInfo c = terrain.queryColumn(p[0], p[1]);
                String at = p[0] + "," + p[1];
                assertTrue(c.waterLevel() != NativeCubeGenerator.NO_WATER && c.waterLevel() > c.height(),
                    "the lake is still water at " + at);
                assertNotEquals(BiomeType.OCEAN.ordinal(), c.biome(), "inland lake called OCEAN at " + at);
                assertNotEquals(BiomeType.ICE_FIELDS.ordinal(), c.biome(), "inland lake called frozen sea at " + at);
            }
        }
    }

    /**
     * Beaches stand by the sea only: the same lake's low shore (in the continent field's beach band, ~km from the sea)
     * had BEACH / frozen-shore columns until the lattice checked for the sea nearby.
     */
    @Test
    void theLakeShoreIsNoBeach() {
        assumeTrue(NativeTerrain.isAvailable(), "libstonebreak_worldgen not built");
        try (NativeTerrain terrain = NativeTerrain.create(SEED, TerrainGeneratorType.STANDARD,
                TerrainScalePreset.ONE_TO_FOUR, null)) {
            assumeTrue(terrain.standardShape() == StandardShapeVersion.V3, "shape 3 only");
            int shoreColumns = 0;
            for (int z = -100260; z <= -100060; z += 4) {
                for (int x = -63200; x <= -62980; x += 4) {
                    NativeCubeGenerator.ColumnInfo c = terrain.queryColumn(x, z);
                    boolean dry = c.waterLevel() == NativeCubeGenerator.NO_WATER || c.waterLevel() <= c.height();
                    if (!dry || c.height() > 66) continue;
                    shoreColumns++;
                    assertNotEquals(BiomeType.BEACH.ordinal(), c.biome(), "beach on a lake shore at " + x + "," + z);
                    assertNotEquals(BiomeType.ICE_FIELDS.ordinal(), c.biome(), "frozen shore on a lake at " + x + "," + z);
                }
            }
            assertTrue(shoreColumns > 20, "the box holds the lake's low shore (" + shoreColumns + ")");
            // ... while a sea coast keeps its beach
            int beach = 0;
            for (int z = -9224; z <= -9096; z += 2) {
                for (int x = -33024; x <= -32896; x += 2) {
                    beach += terrain.queryColumn(x, z).biome() == BiomeType.BEACH.ordinal() ? 1 : 0;
                }
            }
            assertTrue(beach > 0, "the sea coast near -32960,-9160 keeps its beach");
        }
    }

    /**
     * The terrain mapper's far zoom (no rivers) gives a lake the same biome, water and bed as the world's column, so a
     * lake never reads as sea until zoomed in. Points: the taiga lake above and coastal-plain ponds a few hundred
     * blocks from a bay that the pointwise rule (and a 64-block coarse grid) called sea.
     */
    @Test
    void farZoomShowsTheWorldsLakesAndSea() {
        assumeTrue(NativeTerrain.isAvailable() && NativeCubeGenerator.hasPreviewColumn(),
            "libstonebreak_worldgen not built (or older than sbw_preview_column)");
        try (NativeTerrain terrain = NativeTerrain.create(SEED, TerrainGeneratorType.STANDARD,
                TerrainScalePreset.ONE_TO_FOUR, null)) {
            assumeTrue(terrain.standardShape() == StandardShapeVersion.V3, "shape 3 only");
            NativeCubeGenerator g = terrain.nativeGenerator();
            int[][] points = {{-63152, -100195}, {-63112, -100187}, {-34412, -8216}, {-34396, -8200},
                {-34428, -8184}, {-36000, -30000}};
            int[] near = new int[4], far = new int[4];
            for (int[] p : points) {
                String at = p[0] + "," + p[1];
                g.previewColumn(p[0], p[1], true, near, null);
                g.previewColumn(p[0], p[1], false, far, null);
                assertTrue(near[1] != NativeCubeGenerator.NO_WATER && near[1] > near[0], "water at " + at);
                assertEquals(near[2], far[2], "far-zoom biome at " + at);
                assertEquals(near[1], far[1], "far-zoom water at " + at);
                assertEquals(near[0], far[0], "far-zoom height at " + at);
            }
        }
    }
}
