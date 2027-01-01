package com.stonebreak.world.generation.diffusion;

import com.openmason.engine.cenda.NativeApi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.abi.TerrainModelAbi.sbg_tile_column;
import com.stonebreak.abi.TerrainModelAbi.sbg_tile_rule;
import com.stonebreak.frozen.FrozenBeachRule;
import com.stonebreak.frozen.FrozenDaedalusPreset;
import com.stonebreak.frozen.FrozenDaedalusScale;
import com.stonebreak.frozen.FrozenShadeOverlay;
import com.stonebreak.frozen.FrozenSurfaceChannel;
import com.stonebreak.frozen.FrozenTerrainPipe;
import com.stonebreak.frozen.FrozenTile;
import com.stonebreak.frozen.FrozenTileBiomeMapper;
import com.stonebreak.frozen.FrozenTileBiomes;
import com.stonebreak.frozen.FrozenTileCache;
import com.stonebreak.frozen.FrozenTileHeights;
import com.stonebreak.frozen.FrozenTileLauncher;
import com.stonebreak.frozen.FrozenTileProfiles;
import com.stonebreak.frozen.FrozenTileService;
import com.stonebreak.world.generation.ClimateLayout;
import com.stonebreak.world.generation.HeightCurveVersion;
import com.stonebreak.world.generation.abi.WorldgenAbi.sbw_column_profile;
import com.stonebreak.world.generation.biomes.BiomeType;
import com.stonebreak.world.generation.diffusion.tgmpipe.FakeTerrain;
import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What is read out of the terrain model's tiles, and the worlds it makes them for: libstonebreak against the Java it replaced. */
class TileRulesParityTest {

    private static String text(Scratch.TextCall call) {
        try (Scratch s = Scratch.open()) {
            return s.text(call);
        }
    }

    @Test
    void everyBiomeNumberWithEveryShore() {
        int beaches = 0;
        for (int id = -40; id < 1100; id++) {
            for (int height : new int[] {-384, 0, 59, 60, 63, 64, 65, 66, 67, 68, 71, 72, 75, 76, 639, Integer.MAX_VALUE, Integer.MIN_VALUE}) {
                for (int sea : new int[] {-1, -5, 60, 63, 64, 65, 70}) {
                    for (int band : new int[] {1, 2, 4, 8}) {
                        BiomeType old = FrozenTileBiomeMapper.map((short) id, height, sea, band);
                        assertEquals(old.ordinal(), TerrainModelAbi.sbg_tile_biome(id, height, sea, band), id + " at " + height + " by " + sea + " band " + band);
                        if (old == BiomeType.BEACH) beaches++;
                    }
                }
            }
        }
        assertTrue(beaches > 10_000, "beaches " + beaches);
    }

    @Test
    void worldsAndBeaches() {
        List<String> worlds = FrozenTileLauncher.worlds();
        FrozenDaedalusPreset[] scales = {null, FrozenDaedalusPreset.ONE_TO_FOUR, FrozenDaedalusPreset.ONE_TO_TWO, FrozenDaedalusPreset.ONE_TO_ONE};
        ClimateLayout[] layouts = {null, ClimateLayout.BELTS, ClimateLayout.ZONES, ClimateLayout.LATITUDE};
        HeightCurveVersion[] curves = {null, HeightCurveVersion.V1, HeightCurveVersion.V2};
        try (Arena a = Arena.ofConfined()) {
            MemorySegment rule = sbg_tile_rule.allocate(a);
            for (FrozenDaedalusPreset s : scales) {
                for (HeightCurveVersion c : curves) {
                    int scale = s == null ? -1 : s.ordinal(), curve = c == null ? -1 : c.number();
                    for (ClimateLayout l : layouts) {
                        int layout = l == null ? -1 : l.ordinal();
                        int number = FrozenDaedalusScale.worldIndex(l, s, c);
                        assertEquals(number, TerrainModelAbi.sbg_tile_world(scale, layout, curve));
                        String config = text((out, cap) -> TerrainModelAbi.sbg_tile_world_config(scale, layout, curve, out, cap));
                        assertEquals(FrozenDaedalusScale.worldConfigJson(s, l, c), config);
                        assertEquals(worlds.get(number), config, "as the pipeline hands it on");
                    }
                    TerrainModelAbi.sbg_beach(scale, curve, rule);
                    assertEquals(FrozenBeachRule.of(s, c), new FrozenBeachRule(sbg_tile_rule.get_beach_reach(rule), sbg_tile_rule.get_beach_band(rule),
                        sbg_tile_rule.get_across(rule) != 0));
                }
            }
        }
        for (int i = 0; i < worlds.size(); i++) {
            String world = worlds.get(i);
            for (String[] of : new String[][] {{"fake:nt1", "key"}, {"", ""}, {"m\u00e4h", "\u2603"}}) {
                try (Scratch s = Scratch.open()) {
                    assertEquals(FrozenTileService.namespace(world, of[0], of[1]),
                        s.text((out, cap) -> TerrainModelAbi.sbg_tile_namespace(s.of(world), s.of(of[0]), s.of(of[1]), out, cap)));
                }
            }
        }
    }

    @Test
    void numbersOfThePipeline() {
        for (long blocks : new long[] {Long.MIN_VALUE, -1, 0, 63, 64, 65, 128, 12_671, 12_672, 12_700, 1_000_000, Long.MAX_VALUE}) {
            assertEquals(FrozenTerrainPipe.lodPriority(blocks), TerrainModelAbi.sbg_lod_priority(blocks));
        }
        for (long vram : new long[] {-1, 0, 8192, 16383, 16384, 98304}) {
            for (long ram : new long[] {-1, 16384, 48127, 48128, 131072}) assertEquals(FrozenTileService.lanesFor(vram, ram), TerrainModelAbi.sbg_lanes_for(vram, ram));
        }
        for (long ram : new long[] {-1, 0, 1, 16384, 20000, 32768, 65535, 65536, 262144}) {
            assertEquals(FrozenTileLauncher.defaultHostCacheBytes(ram), TerrainModelAbi.sbg_host_cache_for(ram));
        }
        for (FrozenSurfaceChannel c : FrozenSurfaceChannel.values()) {
            try (Scratch s = Scratch.open()) {
                assertEquals(c.slot(), TerrainModelAbi.sbg_surface_slot(s.of(c.name().toLowerCase())));
                assertEquals(c, FrozenSurfaceChannel.byWireName(c.name().toLowerCase()));
            }
        }
        assertEquals(-2, TerrainModelAbi.sbg_surface_slot(MemorySegment.NULL));
    }

    @Test
    void theShadeKeepsItsDistanceFromTheSea() {
        SplittableRandom r = new SplittableRandom(5);
        int shade = 0, sea = 0;
        try (Arena a = Arena.ofConfined()) {
            for (int i = 0; i < 60_000; i++) {
                long seed = r.nextInt(4);
                FrozenShadeOverlay old = i % 50 == 0 ? FrozenShadeOverlay.NONE : FrozenShadeOverlay.of(seed);
                long x = r.nextLong(-400_000, 400_000), z = r.nextLong(-400_000, 400_000), coast = x + r.nextInt(-20, 200);
                short id = (short) new int[] {1, 8, 29, 108, 23, 17, 6}[r.nextInt(7)];
                BiomeType mapped = r.nextInt(3) == 0 ? BiomeType.BEACH : r.nextBoolean() ? BiomeType.PLAINS : BiomeType.MEADOW;
                MemorySegment rule = NativeTiles.rule(a, 1, 8, false, old.enabled(), seed);
                MemorySegment probe = i == 0 ? sea(a) : lastProbe;
                lastCoast = coast;
                BiomeType was = old.apply(mapped, id, x, z, (px, pz) -> px > lastCoast);
                assertEquals(was.ordinal(), TerrainModelAbi.sbg_tile_shade(rule, mapped.ordinal(), id, x, z, probe, MemorySegment.NULL));
                boolean clear = FrozenShadeOverlay.clearOfSea(x, z, (px, pz) -> px > lastCoast);
                assertEquals(clear ? 1 : 0, TerrainModelAbi.sbg_clear_of_sea(x, z, probe, MemorySegment.NULL));
                if (was == BiomeType.SHADE) shade++;
                if (!clear) sea++;
            }
        }
        assertTrue(shade > 100 && sea > 10_000, shade + " shaded, " + sea + " by the sea");
    }

    private static long lastCoast;
    private static MemorySegment lastProbe;

    private static MemorySegment sea(Arena a) {
        return lastProbe = TerrainModelAbi.sbg_sea_fn.pointer((user, x, z) -> x > lastCoast ? 1 : 0, a);
    }

    // ---- columns ------------------------------------------------------------------------------------------------------------------------

    private static final int SIZE = 256;

    /** The same made-up tiles for both, as the pipeline would have made them. */
    private static final class Both implements AutoCloseable {
        final Map<Long, FrozenTile> old = new HashMap<>();
        final FrozenTileCache frozen;
        final NativeTiles now;
        final StringBuilder oldAsked = new StringBuilder(), nowAsked = new StringBuilder();

        Both(long seed, int lod, int keep) {
            frozen = new FrozenTileCache((s, x, z, l, p) -> {
                oldAsked.append(x).append(',').append(z).append('@').append(p).append(' ');
                return CompletableFuture.completedFuture(tile(seed, x, z));
            }, seed, lod, 0, SIZE, keep);
            now = new NativeTiles((s, x, z, l, p) -> {
                nowAsked.append(x).append(',').append(z).append('@').append(p).append(' ');
                FrozenTile t = tile(seed, x, z);
                byte[][] surface = new byte[FrozenSurfaceChannel.SLOTS][];
                for (int i = 0; i < surface.length; i++) surface[i] = t.surface().plane(i);
                return CompletableFuture.completedFuture(NativeTiles.tile(x, z, x * SIZE, z * SIZE, SIZE, SIZE, surface, t.blockHeights(), t.biomeIds(),
                    t.waterLevels(), t.riverFloors(), t.riverRoofs(), t.riverFlows(), t.carves()));
            }, seed, lod, 0, SIZE, keep);
        }

        private FrozenTile tile(long seed, int x, int z) {
            return old.computeIfAbsent((long) x << 32 | z & 0xFFFFFFFFL, k -> {
                FakeTerrain.Made m = FakeTerrain.made(seed, x, z, SIZE, SIZE);
                boolean rivers = m.planes()[3][0] != -1 || x % 2 == 0;
                return new FrozenTile(x, z, x * SIZE, z * SIZE, x * SIZE + SIZE, z * SIZE + SIZE, SIZE, SIZE, m.planes()[0], m.planes()[1], m.planes()[2],
                    rivers ? m.planes()[3] : null, rivers ? m.planes()[4] : null, z % 2 == 0 ? m.planes()[5] : null, z % 3 == 0 ? null : m.planes()[6],
                    FrozenTileService.surfaceOf(m.surface()));
            });
        }

        @Override
        public void close() {
            now.close();
        }
    }

    @Test
    void singleColumns() {
        SplittableRandom r = new SplittableRandom(11);
        int[] seen = new int[BiomeType.values().length];
        try (Both both = new Both(3, 1, 9); Arena a = Arena.ofConfined()) {
            MemorySegment from = both.now.source(a), out = sbg_tile_column.allocate(a);
            FrozenTileHeights heights = new FrozenTileHeights(both.frozen);
            for (FrozenBeachRule beach : List.of(FrozenBeachRule.LEGACY, new FrozenBeachRule(1, 2, true), new FrozenBeachRule(2, 4, true), new FrozenBeachRule(4, 8, true))) {
                FrozenTileBiomes biomes = new FrozenTileBiomes(both.frozen, beach, FrozenShadeOverlay.of(3));
                MemorySegment rule = NativeTiles.rule(a, beach.reach(), beach.bandBlocks(), beach.crossTile(), true, 3);
                for (int i = 0; i < 2000; i++) {
                    int x = near(r), z = near(r);
                    NativeTiles.check(TerrainModelAbi.sbg_tile_column_get(from, rule, x, z, out));
                    assertEquals(heights.generateHeight(x, z), sbg_tile_column.get_height(out));
                    assertEquals(heights.waterLevel(x, z), sbg_tile_column.get_water(out));
                    assertEquals(heights.riverFloor(x, z), sbg_tile_column.get_river_floor(out));
                    assertEquals(heights.riverRoof(x, z), sbg_tile_column.get_river_roof(out));
                    assertEquals(heights.riverFlow(x, z), sbg_tile_column.get_river_flow(out));
                    BiomeType was = biomes.getBiome(x, z);
                    assertEquals(was.ordinal(), sbg_tile_column.get_biome(out), x + ", " + z);
                    seen[was.ordinal()]++;
                    for (int lod : new int[] {1, 8}) {
                        assertEquals(FrozenTileBiomes.seaProbe(both.frozen, lod).isSea(x, z) ? 1 : 0, TerrainModelAbi.sbg_tile_is_sea(from, lod, x, z));
                    }
                }
            }
        }
        for (BiomeType b : BiomeType.values()) assertTrue(seen[b.ordinal()] > 0, "never saw " + b);
    }

    /** Around the corners where tiles meet, on both sides of zero. */
    private static int near(SplittableRandom r) {
        return (r.nextInt(5) - 2) * SIZE + (r.nextBoolean() ? r.nextInt(-5, 5) : r.nextInt(SIZE));
    }

    @Test
    void columnsForTheGenerator() throws Throwable {
        SplittableRandom r = new SplittableRandom(12);
        int beaches = 0, shade = 0, across = 0;
        for (long seed = 0; seed < 3; seed++) {
            for (int lod : new int[] {1, 2, 4, 8, 16, 32}) {
                FrozenBeachRule beach = seed == 0 ? FrozenBeachRule.LEGACY : new FrozenBeachRule((int) seed * 2, (int) seed * 4, true);
                // Small enough to drop tiles on the way: both ask for the same ones, in the same order.
                try (Both both = new Both(seed, lod, 3); Arena a = Arena.ofConfined()) {
                    FrozenShadeOverlay overlay = seed == 2 ? FrozenShadeOverlay.NONE : FrozenShadeOverlay.of(seed);
                    var old = lod == 1 ? new FrozenTileProfiles.Fine(both.frozen, beach, overlay)
                        : new FrozenTileProfiles.Coarse(lod, both.frozen, beach, overlay);
                    MemorySegment profiles = a.allocate(com.stonebreak.abi.GenerationAbi.sbg_profiles.BYTES, 8);
                    MemorySegment made = TerrainModelAbi.sbg_tile_profiles_create(both.now.source(a), lod,
                        NativeTiles.rule(a, beach.reach(), beach.bandBlocks(), beach.crossTile(), overlay.enabled(), seed), MemorySegment.NULL, profiles);
                    var fill = Linker.nativeLinker().downcallHandle(com.stonebreak.abi.GenerationAbi.sbg_profiles.get_fill(profiles),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS));
                    MemorySegment user = com.stonebreak.abi.GenerationAbi.sbg_profiles.get_user(profiles);
                    long shadeX = shadeCube(overlay);
                    for (int i = 0; i < 18; i++) {
                        int span = SIZE * lod / 32;
                        long cx = i % 3 == 0 ? shadeX + r.nextInt(-3, 3) : (r.nextInt(3) - 1L) * span + r.nextInt(-2, 2), cz = (r.nextInt(3) - 1L) * span + r.nextInt(-2, 2);
                        int[] h = new int[1024], w = new int[1024], f = new int[1024], t = new int[1024];
                        byte[] b = new byte[1024], flow = new byte[1024], surface = new byte[16 * 1024];
                        short[] carve = new short[1024];
                        java.util.Arrays.fill(surface, (byte) 255);
                        assertTrue(old.fill(cx, cz, h, w, f, t, b, flow, carve, surface));
                        MemorySegment p = a.allocate(sbw_column_profile.BYTES, 8);
                        p.asSlice(sbw_column_profile.surface).fill((byte) 255);
                        assertEquals(1, (int) fill.invokeExact(user, cx, cz, p), NativeApi.text(com.stonebreak.abi.GameAbi.sbg_last_error()));
                        String at = "seed " + seed + " lod " + lod + " cube " + cx + ", " + cz;
                        assertArrayEquals(h, p.asSlice(sbw_column_profile.height, 4096).toArray(ValueLayout.JAVA_INT), at);
                        assertArrayEquals(w, p.asSlice(sbw_column_profile.water, 4096).toArray(ValueLayout.JAVA_INT), at);
                        assertArrayEquals(f, p.asSlice(sbw_column_profile.river_floor, 4096).toArray(ValueLayout.JAVA_INT), at);
                        assertArrayEquals(t, p.asSlice(sbw_column_profile.river_roof, 4096).toArray(ValueLayout.JAVA_INT), at);
                        assertArrayEquals(b, p.asSlice(sbw_column_profile.biome, 1024).toArray(ValueLayout.JAVA_BYTE), at);
                        assertArrayEquals(flow, p.asSlice(sbw_column_profile.river_flow, 1024).toArray(ValueLayout.JAVA_BYTE), at);
                        assertArrayEquals(carve, p.asSlice(sbw_column_profile.carve, 2048).toArray(ValueLayout.JAVA_SHORT), at);
                        assertArrayEquals(surface, p.asSlice(sbw_column_profile.surface, 16 * 1024).toArray(ValueLayout.JAVA_BYTE), at);
                        for (byte biome : b) {
                            if (biome == BiomeType.BEACH.ordinal()) beaches++;
                            if (biome == BiomeType.SHADE.ordinal()) shade++;
                        }
                    }
                    assertEquals(both.oldAsked.toString(), both.nowAsked.toString(), "the same tiles were asked for");
                    across += both.oldAsked.toString().split(" ").length;
                    TerrainModelAbi.sbg_tile_profiles_destroy(made);
                }
            }
        }
        assertTrue(beaches > 1000 && shade > 1000 && across > 200, beaches + " beach, " + shade + " Shade, " + across + " tiles");
    }

    private static long shadeCube(FrozenShadeOverlay overlay) {
        for (long x = 0; overlay.enabled() && x < 200_000; x += 64) {
            if (overlay.isShadeRegion(x, 0) && overlay.isShadeRegion(x + 400, 0)) return (x + 200) / 32;
        }
        return 0;
    }
}
