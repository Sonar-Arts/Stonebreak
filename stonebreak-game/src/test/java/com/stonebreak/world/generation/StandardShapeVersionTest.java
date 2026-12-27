package com.stonebreak.world.generation;

import com.stonebreak.world.generation.heightmap.DistilledShape;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Standard shape versions (agent SD, 2026-11-19): shape 2 is the Standard generator distilled from DaedalusTGM-Exp-2.
 * Saved Standard worlds keep shape 1 (missing = {@link StandardShapeVersion#LEGACY}), new ones get shape 2; the LOD
 * cache tag tells them apart; Java's {@link DistilledShape} (terrain mapper previews) builds the same heights as the
 * native generator for shapes 1 and 2. Shape 3 (2026-12-01, the EXP-2 ocean layer) is native only: the Java height
 * path is deprecated (user, 2026-12-01), so Java refuses it.
 */
class StandardShapeVersionTest {

    @Test
    void numbersAndDefaults() {
        assertEquals(StandardShapeVersion.V1, StandardShapeVersion.LEGACY);
        assertEquals(StandardShapeVersion.V3, StandardShapeVersion.CURRENT);
        assertEquals(StandardShapeVersion.V3, StandardShapeVersion.of(3, StandardShapeVersion.LEGACY));
        assertTrue(StandardShapeVersion.V3.surfaceFeatures());
        assertEquals(HeightCurveVersion.V2, StandardShapeVersion.V3.heightCurve());
        assertEquals(StandardShapeVersion.V2.rockBank(), StandardShapeVersion.V3.rockBank());
        assertEquals(StandardShapeVersion.V1, StandardShapeVersion.of(-1, StandardShapeVersion.LEGACY));
        assertEquals(StandardShapeVersion.V1, StandardShapeVersion.of(99, StandardShapeVersion.LEGACY));
        assertEquals(StandardShapeVersion.V2, StandardShapeVersion.of(2, StandardShapeVersion.LEGACY));
        assertEquals(StandardShapeVersion.CURRENT, StandardShapeVersion.orCurrent(null));
        assertFalse(StandardShapeVersion.V1.surfaceFeatures());
        assertTrue(StandardShapeVersion.V2.surfaceFeatures());
        assertEquals(HeightCurveVersion.V1, StandardShapeVersion.V1.heightCurve());
        assertEquals(HeightCurveVersion.V2, StandardShapeVersion.V2.heightCurve());
    }

    @Test
    void shapeOneConfigIsTheOldStandardConfig() {
        NativeCubeGenerator.Config plain = NativeTerrain.config(7L, NativeCubeGenerator.TerrainScalePreset.ONE_TO_FOUR,
            null);
        NativeCubeGenerator.Config v1 = NativeTerrain.config(7L, NativeCubeGenerator.TerrainScalePreset.ONE_TO_FOUR,
            null);
        NativeTerrain.applyStandardShape(v1, NativeCubeGenerator.TerrainScalePreset.ONE_TO_FOUR, StandardShapeVersion.V1);
        assertEquals(plain.flags, v1.flags, "shape 1 adds no flags");
        assertEquals(1, v1.standardShape);
        assertNull(v1.curveRates, "shape 1 keeps the scale's v1 curve");
        NativeCubeGenerator.Config v2 = NativeTerrain.config(7L, NativeCubeGenerator.TerrainScalePreset.ONE_TO_FOUR,
            null);
        NativeTerrain.applyStandardShape(v2, NativeCubeGenerator.TerrainScalePreset.ONE_TO_FOUR, StandardShapeVersion.V2);
        assertEquals(2, v2.standardShape);
        assertEquals(32.0, v2.curveRates[0], "v2 deep-ocean rate");
        assertEquals(10.0, v2.curveKnots[2], "v2 narrow shore blend");
        assertNotEquals(0, v2.flags & NativeCubeGenerator.FLAG_SEA_FLOOR);
        NativeCubeGenerator.Config v3 = NativeTerrain.config(7L, NativeCubeGenerator.TerrainScalePreset.ONE_TO_FOUR,
            null);
        NativeTerrain.applyStandardShape(v3, NativeCubeGenerator.TerrainScalePreset.ONE_TO_FOUR, StandardShapeVersion.V3);
        assertEquals(3, v3.standardShape);
        assertArrayEquals(v2.curveRates, v3.curveRates, "shape 3 keeps shape 2's curve");
        assertArrayEquals(v2.curveKnots, v3.curveKnots);
        assertEquals(v2.flags, v3.flags, "shape 3 keeps shape 2's surface features");
    }

    @Test
    void lodTagsKeepShapeOneAndNameShapeTwo() {
        assumeTrue(NativeTerrain.isAvailable(), NativeCubeGenerator.unavailableReason());
        assumeTrue(NativeCubeGenerator.standardShapeMax() >= 2, "worldgen lib predates Standard shape 2");
        try (NativeTerrain v1 = NativeTerrain.create(11L, TerrainGeneratorType.STANDARD,
                NativeCubeGenerator.TerrainScalePreset.ONE_TO_FOUR, null, null, null, StandardShapeVersion.V1, null);
             NativeTerrain v2 = NativeTerrain.create(11L, TerrainGeneratorType.STANDARD,
                NativeCubeGenerator.TerrainScalePreset.ONE_TO_FOUR, null, null, null, StandardShapeVersion.V2, null)) {
            assertEquals("native-standard-one_to_four", v1.lodCacheTag());
            assertEquals("native-standard-one_to_four-s2", v2.lodCacheTag());
            assertEquals(StandardShapeVersion.V2, v2.standardShape());
        }
        assumeTrue(NativeCubeGenerator.standardShapeMax() >= 3, "worldgen lib predates Standard shape 3");
        try (NativeTerrain v3 = NativeTerrain.create(11L, TerrainGeneratorType.STANDARD,
                NativeCubeGenerator.TerrainScalePreset.ONE_TO_FOUR, null, null, null, StandardShapeVersion.V3, null)) {
            assertEquals("native-standard-one_to_four-s3", v3.lodCacheTag());
            assertEquals(StandardShapeVersion.V3, v3.standardShape());
        }
    }

    /**
     * Java DistilledShape heights vs native raw heights (inside the old [1, 255) frame Java clamps to). The formula is
     * port arithmetic on both sides, but the noise is not one build: Java samples the engine's FastNoise2
     * ({@code ck_gen_grid_2d}, libcenda_kernels), the worldgen lib its own static FastNoise2 - their SIMD levels may round
     * the last float bit differently, and a floor at a block edge then flips a column (2026-11-19: shape 1, unchanged
     * code, already did). So: nearly every column equal, never more than a few blocks apart, and shape 2 no worse.
     */
    @Test
    void javaShapeMatchesNative() {
        assumeTrue(NativeTerrain.isAvailable(), NativeCubeGenerator.unavailableReason());
        assumeTrue(NativeCubeGenerator.standardShapeMax() >= 2, "worldgen lib predates Standard shape 2");
        for (StandardShapeVersion v : new StandardShapeVersion[] {StandardShapeVersion.V1, StandardShapeVersion.V2}) {
            int compared = 0, equal = 0, maxDiff = 0;
            for (long seed : new long[] {20261119L, -77L}) {
                DistilledShape shape = new DistilledShape(seed, v);
                assertEquals(v != StandardShapeVersion.V1, shape.isV2());
                try (NativeTerrain t = NativeTerrain.create(seed, TerrainGeneratorType.STANDARD,
                        NativeCubeGenerator.TerrainScalePreset.ONE_TO_FOUR, null, null, null, v, null)) {
                    int n = 64, stride = 37;
                    int[] heights = new int[n * n];
                    int[] water = new int[n * n];
                    t.sampleRawColumns(-1200, -1300, n, stride, heights, water, null);
                    DistilledShape.Column c = new DistilledShape.Column();
                    for (int ix = 0; ix < n; ix++) {
                        for (int iz = 0; iz < n; iz++) {
                            shape.column(-1200 + ix * stride, -1300 + iz * stride, c);
                            int nat = heights[ix * n + iz];
                            if (nat <= 1 || nat >= StandardTerrain.WORLD_HEIGHT - 1) {
                                continue;   // Java clamps to the old column
                            }
                            compared++;
                            equal += nat == c.height ? 1 : 0;
                            maxDiff = Math.max(maxDiff, Math.abs(nat - c.height));
                        }
                    }
                }
            }
            System.out.printf("[standard-shape] %s: Java == native on %d of %d columns, max diff %d%n", v, equal,
                compared, maxDiff);
            assertTrue(compared > 4000, "compared " + compared);
            assertTrue(equal >= compared * 0.98, v + ": " + equal + " of " + compared + " equal");
            assertTrue(maxDiff <= 8, v + ": max diff " + maxDiff);
        }
    }

    /** Shape 3 has no Java mirror: asking Java for it (explicitly or as CURRENT) fails instead of building shape 2. */
    @Test
    void javaRefusesShapeThree() {
        assertThrows(UnsupportedOperationException.class, () -> new DistilledShape(1L, StandardShapeVersion.V3));
        assertThrows(UnsupportedOperationException.class, () -> new DistilledShape(1L, (StandardShapeVersion) null));
    }

    /**
     * Shape 3's ocean layer (basins, the abyss, trenches, ridges, hotspots, coast provinces) is far from spawn: the
     * native far field is mostly sea, unlike shape 2's (EXP-2's continentalness), with abyssal depths.
     */
    @Test
    @Tag("data")
    void shapeThreeDrownsTheFarField() {
        assumeTrue(NativeTerrain.isAvailable(), NativeCubeGenerator.unavailableReason());
        assumeTrue(NativeCubeGenerator.standardShapeMax() >= 3, "worldgen lib predates Standard shape 3");
        int compared = 0, sea3 = 0, sea2 = 0, deep = 0;
        for (long seed : new long[] {7L, 20261119L}) {
            try (NativeTerrain t = NativeTerrain.create(seed, TerrainGeneratorType.STANDARD,
                    NativeCubeGenerator.TerrainScalePreset.ONE_TO_FOUR, null, null, null, StandardShapeVersion.V3, null);
                 NativeTerrain t2 = NativeTerrain.create(seed, TerrainGeneratorType.STANDARD,
                    NativeCubeGenerator.TerrainScalePreset.ONE_TO_FOUR, null, null, null, StandardShapeVersion.V2,
                    null)) {
                int n = 64, stride = 4093, x0 = -131000, z0 = -129000;
                int[] heights = new int[n * n], water = new int[n * n];
                int[] heights2 = new int[n * n], water2 = new int[n * n];
                t.sampleRawColumns(x0, z0, n, stride, heights, water, null);
                t2.sampleRawColumns(x0, z0, n, stride, heights2, water2, null);
                for (int i = 0; i < n * n; i++) {
                    compared++;
                    sea3 += heights[i] < StandardTerrain.SEA_LEVEL ? 1 : 0;
                    sea2 += heights2[i] < StandardTerrain.SEA_LEVEL ? 1 : 0;
                    deep += heights[i] < StandardTerrain.SEA_LEVEL - 100 ? 1 : 0;
                }
            }
        }
        System.out.printf("[standard-shape] V3 far field: sea %d of %d (shape 2 %d), deeper than 100 blocks %d%n", sea3,
            compared, sea2, deep);
        assertTrue(sea3 > sea2 + compared / 5, "the basins drown the far field: sea " + sea3 + " vs shape 2 " + sea2);
        assertTrue(deep > compared / 10, "abyssal depths: " + deep);
    }
}
