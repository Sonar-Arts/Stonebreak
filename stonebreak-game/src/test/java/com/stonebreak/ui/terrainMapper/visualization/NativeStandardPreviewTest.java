package com.stonebreak.ui.terrainMapper.visualization;

import com.stonebreak.ui.terrainMapper.visualization.impl.HeightVisualizer;
import com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset;
import com.stonebreak.world.generation.NativeTerrain;
import com.stonebreak.world.generation.TerrainGeneratorType;
import com.stonebreak.world.operations.WorldConfiguration;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The terrain mapper's Standard modes are the native generator's own columns at the chosen scale: heights and biomes
 * exactly what the world builds (rivers and lakes up close), the shape fields in their ranges and consistent with the
 * coast, the same fields at every zoom.
 */
class NativeStandardPreviewTest {

    private static final long SEED = 20260820L;

    @Test
    @Tag("data")
    void heightIsTheWorldGeneratorsColumnHeight() {
        assumeNative();
        for (TerrainScalePreset scale : TerrainScalePreset.values()) {
            try (NativeStandardColumns columns = NativeStandardColumns.open(SEED, scale);
                 NativeTerrain terrain = NativeTerrain.create(SEED, TerrainGeneratorType.STANDARD, scale, null)) {
                for (int i = 0; i < 16; i++) {
                    int x = i * 977 - 5000, z = i * -613 + 2000;
                    var world = terrain.queryColumn(x, z);
                    assertEquals(world.height(), columns.height(x, z), 0f, scale + " at " + x + "," + z);
                    assertEquals(world.biome(), columns.channel(PreviewChannel.BIOME, x, z, true), 0f,
                        scale + " biome at " + x + "," + z);
                }
            }
        }
    }

    @Test
    @Tag("data")
    void theScaleChangesThePreview() {
        assumeNative();
        try (NativeStandardColumns quarter = NativeStandardColumns.open(SEED, TerrainScalePreset.ONE_TO_FOUR);
             NativeStandardColumns half = NativeStandardColumns.open(SEED, TerrainScalePreset.ONE_TO_TWO)) {
            int differing = 0;
            for (int i = 0; i < 64; i++) {
                int x = i * 331 - 9000, z = i * 173;
                if (quarter.height(x, z) != half.height(x, z)) differing++;
            }
            assertNotEquals(0, differing);
        }
    }

    @Test
    void aClosedSourceAnswersNaN() {
        assumeNative();
        NativeStandardColumns columns = NativeStandardColumns.open(SEED, TerrainScalePreset.ONE_TO_FOUR);
        columns.close();
        assertTrue(Float.isNaN(columns.height(0, 0)));
        columns.close(); // idempotent
    }

    @Test
    @Tag("data")
    void theShapeFieldsAreInRangeAndAgreeWithTheCoast() {
        assumeNative();
        try (NativeStandardColumns columns = NativeStandardColumns.open(SEED, TerrainScalePreset.ONE_TO_FOUR)) {
            float[] out = new float[PreviewChannel.COUNT];
            int inland = 0, inlandDry = 0, seaward = 0, seawardWet = 0;
            for (int i = 0; i < 40; i++) {
                for (int j = 0; j < 40; j++) {
                    int x = i * 1637 - 32_000, z = j * 1499 - 30_000;
                    columns.overviewColumns().sample(x, z, out);
                    for (PreviewChannel unit : new PreviewChannel[]{PreviewChannel.RANGES, PreviewChannel.RUGGEDNESS,
                            PreviewChannel.TEMPERATURE, PreviewChannel.MOISTURE}) {
                        float v = out[unit.ordinal()];
                        assertTrue(v >= 0f && v <= 1f, unit + " " + v + " at " + x + "," + z);
                    }
                    float c = out[PreviewChannel.CONTINENT.ordinal()];
                    assertTrue(Float.isFinite(c), "continentalness at " + x + "," + z);
                    boolean wet = out[PreviewChannel.WATER.ordinal()] > out[PreviewChannel.HEIGHT.ordinal()];
                    if (c > 0.3f) {
                        inland++;
                        inlandDry += wet ? 0 : 1;
                    } else if (c < -0.3f) {
                        seaward++;
                        seawardWet += wet ? 1 : 0;
                    }
                }
            }
            assertTrue(inland > 50 && seaward > 50, "both sides sampled: inland " + inland + ", seaward " + seaward);
            assertTrue(inlandDry >= inland * 0.9, "far inland is land: " + inlandDry + "/" + inland);
            assertTrue(seawardWet >= seaward * 0.9, "far seaward is sea: " + seawardWet + "/" + seaward);
        }
    }

    @Test
    void theFieldsAreTheSameAtEveryZoom() {
        assumeNative();
        try (NativeStandardColumns columns = NativeStandardColumns.open(SEED, TerrainScalePreset.ONE_TO_FOUR)) {
            float[] near = new float[PreviewChannel.COUNT], far = new float[PreviewChannel.COUNT];
            for (int i = 0; i < 64; i++) {
                int x = i * 37 + 1000, z = i * -53 + 400;
                columns.columns().sample(x, z, near);
                columns.overviewColumns().sample(x, z, far);
                for (PreviewChannel f : new PreviewChannel[]{PreviewChannel.CONTINENT, PreviewChannel.RANGES,
                        PreviewChannel.RUGGEDNESS, PreviewChannel.TEMPERATURE, PreviewChannel.MOISTURE}) {
                    assertEquals(far[f.ordinal()], near[f.ordinal()], 0f, f + " at " + x + "," + z);
                }
            }
        }
    }

    @Test
    void riverCodesFollowTheWater() {
        int dry = com.stonebreak.world.generation.diffusion.TerrainTile.NO_WATER;
        assertEquals(3, NativeStandardColumns.riverCode(60, 63, 3), "a river column carries its octant");
        assertEquals(com.stonebreak.ui.terrainMapper.visualization.impl.diffusion.RiverVisualizer.STILL,
            NativeStandardColumns.riverCode(40, 64, -1), "standing water without flow is still");
        assertEquals(com.stonebreak.ui.terrainMapper.visualization.impl.diffusion.RiverVisualizer.DRY,
            NativeStandardColumns.riverCode(80, dry, -1), "dry land");
        assertEquals(com.stonebreak.ui.terrainMapper.visualization.impl.diffusion.RiverVisualizer.DRY,
            NativeStandardColumns.riverCode(70, 70, 2), "water level at the ground is not a river");
    }

    private static void assumeNative() {
        assumeTrue(NativeTerrain.isAvailable() && com.stonebreak.world.generation.NativeCubeGenerator.hasPreviewColumn(),
            "libstonebreak_worldgen not built (or older than sbw_preview_column)");
    }

    @Test
    void heightColoursSpanTheWholeWorld() {
        assertEquals(0f, HeightVisualizer.normalizeWorldY(WorldConfiguration.MIN_Y));
        assertEquals(1f, HeightVisualizer.normalizeWorldY(WorldConfiguration.MAX_Y));
        assertEquals((64f - WorldConfiguration.MIN_Y) / WorldConfiguration.HEIGHT,
            HeightVisualizer.normalizeWorldY(64), 1e-6f);
        assertEquals(0f, HeightVisualizer.normalizeWorldY(Float.NaN));
        assertEquals(1f, HeightVisualizer.normalizeWorldY(5000));
    }
}
