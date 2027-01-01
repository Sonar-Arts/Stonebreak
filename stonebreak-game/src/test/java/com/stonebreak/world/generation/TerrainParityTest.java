package com.stonebreak.world.generation;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.GenerationAbi;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.frozen.FrozenClimateLayout;
import com.stonebreak.frozen.FrozenFastLodQuality;
import com.stonebreak.frozen.FrozenHeightCurveVersion;
import com.stonebreak.frozen.FrozenNativeCubeGenerator;
import com.stonebreak.frozen.FrozenNativeTerrain;
import com.stonebreak.frozen.FrozenOctreeLod;
import com.stonebreak.frozen.FrozenShadeRegions;
import com.stonebreak.frozen.FrozenStandardShapeVersion;
import com.stonebreak.frozen.FrozenTerrainModelRef;
import com.stonebreak.frozen.FrozenWorldFeatureVersion;
import com.stonebreak.world.fastlod.FastLodQuality;
import com.stonebreak.world.fastlod.OctreeLod;
import com.stonebreak.world.generation.NativeCubeGenerator.HeightCurveSpec;
import com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset;
import com.stonebreak.world.generation.abi.WorldgenAbi;
import com.stonebreak.world.generation.abi.WorldgenAbi.sbw_gen_config;
import com.stonebreak.world.generation.biomes.BiomeType;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What libstonebreak tells the generator, and what it answers, against the Java before it (#480): the same seed gives the same terrain. */
class TerrainParityTest {

    private static final long[] SEEDS = {0L, 12L, -7_777_777_777L, Long.MIN_VALUE};
    private static final String[] SWITCHES = {"stonebreak.shade", "stonebreak.boulders", "stonebreak.landSurface", "stonebreak.vegetation"};

    private static FrozenNativeCubeGenerator.TerrainScalePreset old(TerrainScalePreset p) {
        return FrozenNativeCubeGenerator.TerrainScalePreset.values()[p.ordinal()];
    }

    private static FrozenNativeCubeGenerator.Config oldConfig(long seed, TerrainGeneratorType type, TerrainScalePreset scale, ClimateLayout layout,
                                                              HeightCurveVersion curve, WorldFeatureVersion features, StandardShapeVersion shape,
                                                              FrozenNativeCubeGenerator.ColumnProfiles profiles) {
        return FrozenNativeTerrain.configOf(seed, type, old(scale), FrozenClimateLayout.values()[layout.ordinal()],
            FrozenHeightCurveVersion.of(curve.number()), FrozenWorldFeatureVersion.of(features.number()), FrozenStandardShapeVersion.of(shape.number()),
            null, profiles);
    }

    /** The config's bytes, without the two addresses in it and with the block flags behind them. */
    private static byte[] bytes(MemorySegment config) {
        long flags = sbw_gen_config.get_block_flags(config).address();
        int count = sbw_gen_config.get_block_flags_count(config);
        sbw_gen_config.set_block_flags(config, MemorySegment.NULL);
        sbw_gen_config.set_column_fn(config, MemorySegment.NULL);
        sbw_gen_config.set_column_user(config, MemorySegment.NULL);
        byte[] own = config.toArray(ValueLayout.JAVA_BYTE);
        byte[] table = MemorySegment.ofAddress(flags).reinterpret(2L * count).toArray(ValueLayout.JAVA_BYTE);
        byte[] all = Arrays.copyOf(own, own.length + table.length);
        System.arraycopy(table, 0, all, own.length, table.length);
        return all;
    }

    private static void compareConfigs(boolean everything) {
        int compared = 0;
        List<byte[]> different = new ArrayList<>();
        for (TerrainGeneratorType type : TerrainGeneratorType.values()) {
            for (TerrainScalePreset scale : TerrainScalePreset.values()) {
                for (ClimateLayout layout : ClimateLayout.values()) {
                    for (HeightCurveVersion curve : HeightCurveVersion.values()) {
                        for (WorldFeatureVersion features : WorldFeatureVersion.values()) {
                            for (StandardShapeVersion shape : StandardShapeVersion.values()) {
                                if (!everything && compared++ % 9 != 0) continue;
                                long seed = SEEDS[compared % SEEDS.length];
                                try (Arena a = Arena.ofConfined()) {
                                    byte[] was = bytes(FrozenNativeCubeGenerator.bytes(
                                        oldConfig(seed, type, scale, layout, curve, features, shape, (_, _, _, _, _, _, _, _, _) -> true), a));
                                    MemorySegment world = NativeTerrain.describe(a, seed, type, scale, layout, curve, features, shape, null);
                                    MemorySegment config = sbw_gen_config.allocate(a);
                                    GameLibrary.check(GenerationAbi.sbg_terrain_config(GameContent.handle(), world, config));
                                    byte[] is = bytes(config);
                                    assertArrayEquals(was, is, type + " " + scale + " " + layout + " " + curve + " " + features + " " + shape);
                                    if (different.stream().noneMatch(d -> Arrays.equals(d, is))) different.add(is);
                                }
                            }
                        }
                    }
                }
            }
        }
        assertTrue(different.size() > 20, "configs that differ: " + different.size());
    }

    @Test
    void theGeneratorIsToldTheSameInEveryKindOfWorld() {
        assertTrue(NativeTerrain.isAvailable(), NativeCubeGenerator.unavailableReason());
        compareConfigs(true);
    }

    @Test
    void theSameIsSwitchedOffForComparisons() {
        assertTrue(NativeTerrain.isAvailable(), NativeCubeGenerator.unavailableReason());
        for (int off = 1; off < 1 << SWITCHES.length; off++) {
            try {
                for (int i = 0; i < SWITCHES.length; i++) if ((off >> i & 1) != 0) System.setProperty(SWITCHES[i], i == 1 ? "OFF" : "off");
                compareConfigs(false);
            } finally {
                for (String s : SWITCHES) System.clearProperty(s);
            }
        }
    }

    // ---- choices and tables ----------------------------------------------------------------------------------------------------------

    private static List<Object> parts(double... numbers) {
        List<Object> out = new ArrayList<>();
        for (double d : numbers) out.add(Double.doubleToRawLongBits(d));
        return out;
    }

    @Test
    void heightCurvesAreTheSame() {
        for (TerrainScalePreset scale : TerrainScalePreset.values()) {
            assertEquals(old(scale).name(), scale.name());
            assertEquals(old(scale).horizontalMetresPerBlock(), scale.horizontalMetresPerBlock());
            assertArrayEquals(old(scale).curveRates(), scale.curveRates());
            assertArrayEquals(old(scale).curveKnots(), scale.curveKnots());
            for (HeightCurveVersion version : HeightCurveVersion.values()) {
                FrozenNativeCubeGenerator.HeightCurveSpec was = old(scale).heightCurve(FrozenHeightCurveVersion.of(version.number()));
                HeightCurveSpec is = scale.heightCurve(version);
                assertEquals(was.version().number(), is.version().number());
                assertArrayEquals(was.rates(), is.rates());
                assertArrayEquals(was.knots(), is.knots());
                assertEquals(parts(was.shelfMetresPerBlock(), was.shelfBaseM(), was.shelfBlendM(), was.shallowMetresPerBlock(), was.shallowBaseM(),
                        was.shallowBlendM()),
                    parts(is.shelfMetresPerBlock(), is.shelfBaseM(), is.shelfBlendM(), is.shallowMetresPerBlock(), is.shallowBaseM(), is.shallowBlendM()));
            }
        }
    }

    private static final String[] WORDS = {"belts", "Zones", "LATITUDE", " zones ", "belt", "", " ", "\t", "1", "2", "3", "0", "-1", "+2", " 2 ", "02", "V1", "v2", "V3",
        "V", "2.0", "99999999999", "standard", "DIFFUSION", " Diffusion\n", "noise", "low", "Medium", "HIGH", "ultra ", "ultra", "checkpoints/v4", "checkpoints\\exp2-r3\\",
        "/a/b/", "/", "//", "a", "\u00e4/\u00f6", "\u00a0zones"};

    @Test
    void textsAreReadTheSame() {
        for (int i = -1; i < WORDS.length; i++) {
            String text = i < 0 ? null : WORDS[i];
            assertEquals(name(FrozenClimateLayout.parse(text)), name(ClimateLayout.parse(text)), text);
            assertEquals(name(FrozenHeightCurveVersion.parse(text, null)), name(HeightCurveVersion.parse(text, null)), text);
            assertEquals(oldType(text), name(TerrainGeneratorType.parse(text, null)), text);
            assertEquals(FrozenFastLodQuality.parse(text).name(), FastLodQuality.parse(text).name(), text);
            for (String id : new String[] {null, "", " ", "0123456789abcdef", "short"}) {
                FrozenTerrainModelRef was = FrozenTerrainModelRef.parse(text, id);
                TerrainModelRef is = TerrainModelRef.parse(text, id);
                assertEquals(was.path() + "|" + was.contentId() + "|" + was.displayName(), is.path() + "|" + is.contentId() + "|" + is.displayName(), text);
            }
        }
    }

    /** {@code TerrainGeneratorType.parse} as it was. */
    private static String oldType(String name) {
        if (name != null) {
            for (TerrainGeneratorType type : TerrainGeneratorType.values()) {
                if (type.name().equalsIgnoreCase(name.trim())) return type.name();
            }
        }
        return null;
    }

    private static String name(Enum<?> e) {
        return e == null ? null : e.name();
    }

    @Test
    void versionsAreTheSame() {
        for (ClimateLayout l : ClimateLayout.values()) {
            FrozenClimateLayout was = FrozenClimateLayout.values()[l.ordinal()];
            assertEquals(was.name() + was.value() + was.label() + FrozenClimateLayout.next(was), l.name() + l.value() + l.label() + ClimateLayout.next(l));
        }
        assertEquals(FrozenClimateLayout.DEFAULT.name(), ClimateLayout.DEFAULT.name());
        assertEquals(FrozenHeightCurveVersion.LEGACY + " " + FrozenHeightCurveVersion.CURRENT, HeightCurveVersion.LEGACY + " " + HeightCurveVersion.CURRENT);
        assertEquals(FrozenStandardShapeVersion.LEGACY + " " + FrozenStandardShapeVersion.CURRENT, StandardShapeVersion.LEGACY + " " + StandardShapeVersion.CURRENT);
        assertEquals(FrozenWorldFeatureVersion.LEGACY + " " + FrozenWorldFeatureVersion.CURRENT, WorldFeatureVersion.LEGACY + " " + WorldFeatureVersion.CURRENT);
        for (long n : new long[] {Long.MIN_VALUE, -1, 0, 1, 2, 3, 4, 5, 6, 7, 1L << 32, (1L << 32) + 1, Long.MAX_VALUE}) {
            assertEquals(name(FrozenStandardShapeVersion.of(n, null)), name(StandardShapeVersion.of(n, null)), "" + n);
            assertEquals(name(FrozenWorldFeatureVersion.of(n, null)), name(WorldFeatureVersion.of(n, null)), "" + n);
            assertEquals(name(FrozenHeightCurveVersion.of((int) n)), name(HeightCurveVersion.of((int) n)), "" + n);
        }
        for (WorldFeatureVersion f : WorldFeatureVersion.values()) {
            FrozenWorldFeatureVersion was = FrozenWorldFeatureVersion.of(f.number());
            assertEquals(was.name() + was.boulders() + was.rockBank() + was.landSurface() + was.vegetation() + was.shade(),
                f.name() + f.boulders() + f.rockBank() + f.landSurface() + f.vegetation() + f.shade());
        }
    }

    @Test
    void theShadeIsInTheSamePlaces() {
        Random r = new Random(480);
        int inside = 0;
        for (int i = 0; i < 200_000; i++) {
            long seed = i % 4 == 0 ? r.nextLong() : SEEDS[i % SEEDS.length];
            long span = i % 3 == 0 ? 3000 : i % 3 == 1 ? 10_000_000 : 1L << 52;
            long x = r.nextLong(-span, span), z = r.nextLong(-span, span);
            boolean shade = FrozenShadeRegions.isShadeRegion(seed, x, z);
            assertEquals(shade, GenerationAbi.sbg_shade_region(seed, x, z) != 0, seed + " " + x + " " + z);
            if (shade) inside++;
        }
        assertTrue(inside > 3000, "places in the Shade: " + inside);
    }

    // ---- the far terrain ---------------------------------------------------------------------------------------------------------------

    @Test
    void theFarTerrainIsCutTheSame() {
        for (FastLodQuality q : FastLodQuality.values()) {
            FrozenFastLodQuality was = FrozenFastLodQuality.valueOf(q.name());
            assertEquals(was.label() + was.blocksPerCell(), q.label() + q.blocksPerCell());
        }
        Random r = new Random(1);
        for (int i = 0; i < 20_000; i++) {
            int cells = i % 3 == 0 ? 48 : r.nextInt(-10, 400), radius = i % 5 == 0 ? r.nextInt() : r.nextInt(0, 30_000), near = r.nextInt(-100, 500);
            assertEquals(FrozenOctreeLod.policy(cells, radius, near), OctreeLod.policy(cells, radius, near));
        }
        assertEquals(FrozenOctreeLod.contentVersion(), lodVersion());
    }

    private static long lodVersion() {
        return GenerationAbi.sbg_lod_content_version(GameContent.handle(), com.stonebreak.config.Settings.getInstance().getLeafTransparency() ? 1 : 0);
    }

    /** Columns whose heights say which lod they are of. */
    private static final class Steps implements NativeCubeGenerator.ColumnProfiles {
        final int lod;
        final List<int[]> sizes = new ArrayList<>();
        boolean closed;

        Steps(int lod) {
            this.lod = lod;
        }

        @Override
        public boolean fill(long cx, long cz, int[] height, int[] water, int[] floor, int[] roof, byte[] biome, byte[] flow, short[] carve) {
            for (int i = 0; i < 1024; i++) {
                if (height[i] != 0 || water[i] != 0 || floor[i] != 0 || roof[i] != 0 || biome[i] != 0 || flow[i] != 0 || carve[i] != 0) return false;
            }
            Arrays.fill(height, 100 + lod);
            Arrays.fill(water, (cx & 1) == 0 ? NativeCubeGenerator.NO_WATER : 130);
            for (int i = 0; i < 1024; i++) biome[i] = (byte) ((i & 31) < 16 ? BiomeType.TUNDRA : BiomeType.TAIGA).ordinal();
            Arrays.fill(flow, (byte) -1);
            return true;
        }

        @Override
        public void resize(int tiles, int most) {
            sizes.add(new int[] {tiles, most});
        }

        @Override
        public void closeColumns() {
            assertFalse(closed);
            closed = true;
        }
    }

    @Test
    void coarseColumnsAnswerForTheSameDistancesWithAsManyTiles() {
        Random r = new Random(2);
        for (TerrainScalePreset scale : TerrainScalePreset.values()) {
            Map<Integer, Steps> opened = new TreeMap<>(new ConcurrentHashMap<>());
            int overview = FrozenNativeTerrain.overviewLod(old(scale));
            try (NativeTerrain terrain = NativeTerrain.over(5L, scale, WorldFeatureVersion.CURRENT, lod -> {
                Steps s = new Steps(lod);
                opened.put(lod, s);
                return s;
            })) {
                assertEquals("native-diffusion-" + scale.name().toLowerCase() + "-c2", terrain.lodCacheTag().split(":")[0]);
                assertEquals(List.of(1), List.copyOf(opened.keySet()));
                terrain.lodRing(128, 2048, 64);
                int[] first = FrozenNativeTerrain.budget(128, 2048, 64, old(scale));
                for (int stride : new int[] {1, 7, 8, 15, 16, 64}) {
                    int[] h = new int[4], w = new int[4];
                    terrain.sampleRawColumns(0, 0, 2, stride, h, w, null);
                    int lod = stride < 8 ? 1 : stride < 16 ? 2 : overview;
                    assertEquals(100 + lod, h[0], "stride " + stride);
                }
                int[] relief = new int[4];
                terrain.sampleReliefHeights(0, 0, 2, 32, relief);
                assertArrayEquals(new int[] {100 + overview, 100 + overview, 130, 130}, relief);
                // The clouds' biomes, from the same columns; x is the slow index.
                BiomeType[] biomes = new BiomeType[4];
                terrain.sampleReliefBiomes(-32, 0, 2, 16, biomes);
                assertArrayEquals(new BiomeType[] {BiomeType.TUNDRA, BiomeType.TUNDRA, BiomeType.TAIGA, BiomeType.TAIGA}, biomes);
                assertEquals(List.of(1, 2, overview), List.copyOf(opened.keySet()));
                // A source gets its size when it is opened, and then with every ring.
                assertArrayEquals(new int[] {first[0], FrozenNativeTerrainBounds.NEAR}, opened.get(1).sizes.getLast());
                assertArrayEquals(new int[] {first[1], FrozenNativeTerrainBounds.COARSE}, opened.get(2).sizes.getLast());
                assertArrayEquals(new int[] {first[2], FrozenNativeTerrainBounds.COARSE}, opened.get(overview).sizes.getLast());
                for (int i = 0; i < 3000; i++) {
                    int inner = r.nextInt(0, 600), outer = r.nextInt(0, 20_000), cells = r.nextInt(1, 300);
                    terrain.lodRing(inner, outer, cells);
                    int[] budget = FrozenNativeTerrain.budget(inner, outer, cells, old(scale));
                    int[] is = {opened.get(1).sizes.getLast()[0], opened.get(2).sizes.getLast()[0], opened.get(overview).sizes.getLast()[0]};
                    assertArrayEquals(budget, is, inner + " " + outer + " " + cells);
                }
            }
            for (Steps s : opened.values()) assertTrue(s.closed);
        }
    }

    private static final class FrozenNativeTerrainBounds {
        static final int NEAR = 384, COARSE = 128;
    }

    // ---- what comes out ----------------------------------------------------------------------------------------------------------------

    private static void compareLand(long seed, StandardShapeVersion shape, TerrainScalePreset scale, int places, int cubes) {
        Random r = new Random(seed);
        FrozenNativeCubeGenerator.Config config = oldConfig(seed, TerrainGeneratorType.STANDARD, scale, ClimateLayout.DEFAULT, HeightCurveVersion.CURRENT,
            WorldFeatureVersion.CURRENT, shape, null);
        try (Arena a = Arena.ofConfined(); FrozenNativeCubeGenerator was = FrozenNativeCubeGenerator.create(config);
             NativeTerrain is = NativeTerrain.create(seed, TerrainGeneratorType.STANDARD, scale, null, null, null, shape, null)) {
            String tag = FrozenNativeTerrain.tag(TerrainGeneratorType.STANDARD, old(scale), FrozenClimateLayout.DEFAULT, FrozenHeightCurveVersion.CURRENT,
                FrozenStandardShapeVersion.of(shape.number()));
            assertEquals(tag, is.lodCacheTag());
            for (FastLodQuality q : FastLodQuality.values()) {
                FrozenFastLodQuality old = FrozenFastLodQuality.valueOf(q.name());
                try (NativeTerrain.FarLand far = is.openFarLand()) {
                    var source = far.source(q, 3);
                    assertEquals(FrozenNativeTerrain.version(seed, tag) + " " + old.carveLevel() + " " + old.treeLevel() + " 3 false",
                        source.version() + " " + source.carveLevel() + " " + source.treeLevel() + " " + source.threads() + " " + source.keep());
                }
            }
            for (int i = 0; i < places; i++) {
                int x = r.nextInt(-3000, 3000), z = r.nextInt(-3000, 3000);
                FrozenNativeCubeGenerator.ColumnInfo c = was.queryColumn(x, z);
                assertEquals(c.toString(), is.queryColumn(x, z).toString());
                assertEquals(c.height(), is.getFinalTerrainHeightAt(x, z));
                assertEquals(c.waterLevel(), is.getWaterLevelAt(x, z));
                assertEquals(BiomeType.values()[c.biome()], is.getBiomeAt(x, z));
                boolean carved = i % 2 == 0;
                int stride = 1 << (i % 6), n = 5;
                int[] h = new int[n * n], w = new int[n * n], t = new int[n * n], h2 = new int[n * n], w2 = new int[n * n];
                short[] s = new short[n * n];
                BlockType[] s2 = new BlockType[n * n];
                was.sampleColumns(x, z, n, stride, carved, h, w, s, t);
                if (carved) {
                    var trees = new com.stonebreak.world.generation.features.VegetationGenerator.TreeSample[n * n];
                    is.sampleColumns(x, z, n, stride, h2, w2, s2, trees);
                    for (int k = 0; k < t.length; k++) {
                        assertEquals(t[k], trees[k] == null ? 0 : trees[k].kind().ordinal() + 1 | trees[k].trunkHeight() << 8);
                    }
                } else {
                    is.sampleRawColumns(x, z, n, stride, h2, w2, s2);
                }
                assertArrayEquals(h, h2);
                assertArrayEquals(w, w2);
                for (int k = 0; k < s.length; k++) assertEquals(s[k], s2[k].getId());
                int[] ints = new int[4], ints2 = new int[4];
                float[] fields = new float[8], fields2 = new float[8];
                was.previewColumn(x, z, carved, ints, fields);
                is.nativeGenerator().previewColumn(x, z, carved, ints2, fields2);
                assertArrayEquals(ints, ints2);
                assertArrayEquals(fields, fields2);
            }
            int solid = 0;
            for (int i = 0; i < cubes; i++) {
                long cx = r.nextInt(-20, 20), cz = r.nextInt(-20, 20), cy = i % 3 == 0 ? r.nextInt(-12, 5) : 2;
                byte[] one = cube(a, was.generator(), cx, cy, cz), two = cube(a, is.cvGenerator(), cx, cy, cz);
                assertArrayEquals(one, two, "cube " + cx + " " + cy + " " + cz);
                if (one.length > 1) solid++;
                long[] sky = new long[1024], top = new long[1024], sky2 = new long[1024], top2 = new long[1024];
                assertEquals(was.columnSurface(cx, cz, sky, top), is.nativeGenerator().columnSurface(cx, cz, sky2, top2));
                assertArrayEquals(sky, sky2);
                assertArrayEquals(top, top2);
            }
            assertTrue(solid > 0);
        }
    }

    /** A cube's blocks and layers as the engine gets them; one byte when it is all air. */
    private static byte[] cube(Arena a, MemorySegment generator, long cx, long cy, long cz) {
        int cells = 32 * 32 * 32;
        MemorySegment ids = a.allocate(2L * cells, 8), layers = a.allocate(ValueLayout.ADDRESS, 3), water = a.allocate(2L * cells, 8),
            states = a.allocate(2L * cells, 8), snow = a.allocate(2L * cells, 8);
        layers.setAtIndex(ValueLayout.ADDRESS, 0, water);
        layers.setAtIndex(ValueLayout.ADDRESS, 1, states);
        layers.setAtIndex(ValueLayout.ADDRESS, 2, snow);
        int result = WorldgenAbi.sbw_generate_cube(generator, cx, cy, cz, ids, layers);
        assertTrue(result >= 0, "generated");
        if (result == 0) return new byte[1];
        byte[] out = new byte[8 * cells];
        int at = 0;
        for (MemorySegment m : new MemorySegment[] {ids, water, states, snow}) {
            MemorySegment.copy(m, ValueLayout.JAVA_BYTE, 0, out, at, 2 * cells);
            at += 2 * cells;
        }
        return out;
    }

    @Test
    void theSameSeedGivesTheSameLand() {
        assertNotNull(GameContent.handle());
        compareLand(12L, StandardShapeVersion.V1, TerrainScalePreset.ONE_TO_FOUR, 6, 2);
    }

    @Test
    @Tag("data")
    void theSameSeedGivesTheSameLandEverywhere() {
        Random r = new Random(3);
        for (StandardShapeVersion shape : StandardShapeVersion.values()) {
            for (TerrainScalePreset scale : TerrainScalePreset.values()) {
                compareLand(r.nextLong(), shape, scale, 20, 15);
            }
        }
    }
}
