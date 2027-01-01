package com.stonebreak.world.generation;

import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.world.generation.NativeCubeGenerator.ColumnProfiles;
import com.stonebreak.world.generation.diffusion.NativeTiles;
import com.stonebreak.world.generation.diffusion.TerrainTile;
import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * FX2 (2026-11-19): the coarse-LOD column profiles - every block column takes the lod-L tile sample covering it, by
 * the same water / river / biome / surface rules as the full-detail profiles - and the distance-ordered LOD priority.
 */
class CoarseProfilesTest {

    private static final int N = TerrainModelAbi.SBG_TILE_SIZE;   // samples per tile axis

    // Recognisable values of a sample.
    private static int height(int si, int sj) { return 40 + Math.floorMod(si * 7 + sj * 3, 50); }
    private static int biome(int si, int sj) { return Math.floorMod(si + sj, 3); }
    private static int water(int si, int sj) { return (si + sj) % 5 == 0 ? 64 : TerrainTile.NO_WATER; }
    private static int flow(int si, int sj) { return (si & 1) == 0 ? Math.floorMod(sj, 8) : -1; }
    private static int carve(int si, int sj) { return Math.floorMod(si * 31 + sj, 1000); }
    private static int canopy(int si, int sj) { return Math.floorMod(si * 13 + sj * 5, 250); }

    /** One lod tile in sample units. */
    private static MemorySegment tile(int tx, int tz) {
        short[][] planes = new short[7][N * N];
        byte[][] surface = new byte[16][];
        surface[0] = new byte[N * N];
        for (int k = 0; k < N * N; k++) {
            int si = tx * N + k / N, sj = tz * N + k % N;
            int[] values = {height(si, sj), biome(si, sj), water(si, sj), TerrainTile.NO_TUNNEL, TerrainTile.NO_TUNNEL, flow(si, sj), carve(si, sj)};
            for (int p = 0; p < 7; p++) planes[p][k] = (short) values[p];
            surface[0][k] = (byte) canopy(si, sj);
        }
        return NativeTiles.tile(tx, tz, tx * N, tz * N, N, N, surface, planes);
    }

    @Test
    void everyBlockColumnTakesTheSampleCoveringIt() {
        for (int lod : new int[] {2, 4, 8, 16}) {
            AtomicInteger fetches = new AtomicInteger();
            try (Arena arena = Arena.ofConfined(); NativeTiles tiles = new NativeTiles((seed, x, z, l, p) -> {
                fetches.incrementAndGet();
                return CompletableFuture.completedFuture(tile(x, z));
            }, 1, lod, 1, N, 8)) {
                ColumnProfiles p = tiles.columns(lod, NativeTiles.rule(arena, 1, 8, false, false, 0), null);
                long cx = -3, cz = 70;   // negative x and a cube past the first coarse tile on z
                int[] height = new int[1024], water = new int[1024], floor = new int[1024], roof = new int[1024];
                byte[] biome = new byte[1024], flow = new byte[1024];
                short[] carve = new short[1024];
                byte[] surface = new byte[16 * 1024];
                assertTrue(p.fill(cx, cz, height, water, floor, roof, biome, flow, carve, surface));
                assertEquals(1, fetches.get(), "a column cube never straddles two coarse tiles");
                for (int x = 0; x < 32; x++) {
                    for (int z = 0; z < 32; z++) {
                        int si = Math.floorDiv((int) cx * 32 + x, lod), sj = Math.floorDiv((int) cz * 32 + z, lod);
                        int dst = z * 32 + x;
                        assertEquals(height(si, sj), height[dst]);
                        assertEquals(water(si, sj) == TerrainTile.NO_WATER ? NativeCubeGenerator.NO_WATER : water(si, sj), water[dst]);
                        assertEquals(TerrainTile.NO_TUNNEL, floor[dst]);
                        assertEquals(TerrainTile.NO_TUNNEL, roof[dst]);
                        assertEquals(flow(si, sj), flow[dst]);
                        assertEquals(carve(si, sj), carve[dst]);
                        assertEquals(TerrainModelAbi.sbg_tile_biome(biome(si, sj), height(si, sj), -1, 8), biome[dst], "no sample here is the sea");
                        assertEquals((byte) canopy(si, sj), surface[dst]);
                        assertEquals((byte) 0xFF, surface[1024 + dst], "absent channels stay no-data");
                    }
                }
            }
        }
    }

    @Test
    void rejectsLodsThatDoNotTileAColumnCube() {
        try (Arena arena = Arena.ofConfined(); NativeTiles tiles = new NativeTiles((seed, x, z, l, p) -> new CompletableFuture<>(), 1, 1, 1, N, 8)) {
            for (int lod : new int[] {0, 3, 64}) {
                assertThrows(IllegalArgumentException.class, () -> tiles.columns(lod, NativeTiles.rule(arena, 1, 8, false, false, 0), null));
            }
        }
    }

    @Test
    void lodPriorityIsNearestFirstBetweenWorldAndRelief() {
        assertEquals(TerrainModelAbi.SBG_PRIORITY_LOD, TerrainModelAbi.sbg_lod_priority(0));
        assertEquals(TerrainModelAbi.SBG_PRIORITY_LOD, TerrainModelAbi.sbg_lod_priority(-5));
        assertTrue(TerrainModelAbi.sbg_lod_priority(100) < TerrainModelAbi.sbg_lod_priority(1000));
        assertTrue(TerrainModelAbi.sbg_lod_priority(1000) < TerrainModelAbi.sbg_lod_priority(3000));
        assertEquals(TerrainModelAbi.SBG_PRIORITY_LOD_MAX, TerrainModelAbi.sbg_lod_priority(Long.MAX_VALUE / 2));
        assertTrue(TerrainModelAbi.SBG_PRIORITY_WORLD < TerrainModelAbi.SBG_PRIORITY_LOD);
        assertTrue(TerrainModelAbi.SBG_PRIORITY_LOD_MAX < TerrainModelAbi.SBG_PRIORITY_RELIEF);
        assertTrue(TerrainModelAbi.SBG_PRIORITY_RELIEF < TerrainModelAbi.SBG_PRIORITY_PREVIEW);
    }
}
