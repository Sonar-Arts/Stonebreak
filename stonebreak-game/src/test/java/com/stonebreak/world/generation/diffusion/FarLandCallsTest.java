package com.stonebreak.world.generation.diffusion;

import com.openmason.engine.voxel.world.CubeLod;
import com.openmason.engine.voxel.world.CubeWorld;
import com.openmason.engine.voxel.world.LodPolicy;
import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.world.generation.NativeCubeGenerator;
import com.stonebreak.world.generation.TestGenerators;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The far terrain over a generator whose profiles wait for tiles, as a DaedalusTGM-Exp world's do - with made-up tiles that
 * come late, never or not at all: the priority of a tile follows its distance, coarse cells ask the coarse generator, a
 * failing service is asked again, and closing does not wait for tiles.
 */
@Timeout(30)
class FarLandCallsTest {

    /** Tiles of 256 samples; what they contain does not matter, only who asks for them and when they come. */
    private static final class Tiles implements AutoCloseable {
        final Map<Long, CompletableFuture<MemorySegment>> open = new ConcurrentHashMap<>();
        final Map<Long, Integer> priorities = new ConcurrentHashMap<>();
        volatile boolean late, failing;
        final int height;
        final NativeTiles cache = new NativeTiles((seed, x, z, lod, priority) -> {
            long key = (long) x << 32 | z & 0xFFFFFFFFL;
            priorities.merge(key, priority, Math::min);
            if (failing) return CompletableFuture.failedFuture(new TGMPipeException("no service"));
            CompletableFuture<MemorySegment> tile = new CompletableFuture<>();
            open.put(key, tile);
            if (!late) tile.complete(tile(x, z));
            return tile;
        }, 7L, 1, TerrainModelAbi.SBG_PRIORITY_WORLD, 256, 4096);

        Tiles(int height) {
            this.height = height;
        }

        MemorySegment tile(int x, int z) {
            short[] heights = new short[256 * 256], tundra = new short[256 * 256], dry = new short[256 * 256];
            Arrays.fill(heights, (short) height);
            Arrays.fill(tundra, (short) 31);
            Arrays.fill(dry, TerrainTile.NO_WATER);
            return NativeTiles.tile(x, z, x * 256, z * 256, 256, 256, null, heights, tundra, dry);
        }

        NativeCubeGenerator generator(FarLandCalls calls) {
            return TestGenerators.of(0L, 0, cache.columns(1, NativeTiles.rule(Arena.global(), 1, 8, false, false, 0), calls));
        }

        @Override
        public void close() {
            cache.close();
        }
    }

    private final FarLandCalls calls = new FarLandCalls();

    @BeforeEach
    void setUp() {
        assumeTrue(NativeCubeGenerator.isAvailable(), NativeCubeGenerator::unavailableReason);
        assumeTrue(CubeLod.isAvailable(), "cv_lod");
        calls.open();
    }

    private static CubeLod lod(CubeWorld world, NativeCubeGenerator g, int threads) {
        CubeLod lod = CubeLod.create(world, null, null, new CubeLod.Config(5, 0, 0, 1, 1, 0, threads + 1, false));
        lod.setSource(new CubeLod.Source(g.generator(), 1, -1, -1, threads, false));
        lod.setView(new long[] {0, 100, 0}, new LodPolicy(48, 4, 2000, 3, -1));
        return lod;
    }

    private static boolean tick(CubeLod lod, java.util.function.BooleanSupplier until) throws InterruptedException {
        for (long end = System.nanoTime() + 20_000_000_000L; System.nanoTime() < end; Thread.sleep(2)) {
            lod.tick(0);
            if (until.getAsBoolean()) return true;
        }
        return false;
    }

    @Test
    void nearTilesFirstAndCoarseCellsFromTheCoarseGenerator() throws Exception {
        try (Tiles fine = new Tiles(80); Tiles eight = new Tiles(90); Tiles sixteen = new Tiles(100); CubeWorld w = CubeWorld.create(-384, 640, 0, null); NativeCubeGenerator g = fine.generator(calls);
             NativeCubeGenerator g8 = eight.generator(calls); NativeCubeGenerator g16 = sixteen.generator(calls)) {
            g.lodCoarse(8, g8);
            g.lodCoarse(16, g16);
            try (CubeLod lod = lod(w, g, 3)) {
                assertTrue(tick(lod, () -> lod.stats().idle() && lod.stats().fallbackFootprints() == 0));
                short[] ids = new short[32768];
                int[] heights = {80, 80, 80, 90, 100};
                for (int level = 0; level <= 4; level++) {
                    int ny = heights[level] / (32 << level);
                    lod.readNode(level, 0, ny, 0, ids, null);
                    int top = 0;
                    while (top < 32 && ids[CubeWorld.cellIndex(3, top, 3)] != 0) top++;
                    assertEquals(Math.round(heights[level] / (double) (1 << level)), top + 32 * ny, 1, "level " + level);
                }
            }
            int here = fine.priorities.get(0L);
            assertEquals(TerrainModelAbi.SBG_PRIORITY_LOD, here, "under the viewer: right after the chunks being generated");
            for (Tiles t : Set.of(fine, eight, sixteen)) {
                for (var e : t.priorities.entrySet()) {
                    double x = (e.getKey() >> 32) * 256 + 128, z = (int) (long) e.getKey() * 256 + 128;
                    // A tile is asked for by the nearest footprint it lies under; those reach 512 blocks at most.
                    int nearest = TerrainModelAbi.sbg_lod_priority((long) Math.max(0, Math.hypot(x, z) - 182 - 725));
                    int farthest = TerrainModelAbi.sbg_lod_priority((long) Math.hypot(x, z) + 182 + 32);
                    assertTrue(e.getValue() >= nearest && e.getValue() <= farthest, x + ", " + z + ": " + e.getValue());
                }
            }
            // The world itself still asks as urgently as ever.
            g.sampleColumns(100_000, 0, 1, 1, false, new int[1], null, null, null);
            assertEquals(TerrainModelAbi.SBG_PRIORITY_WORLD, fine.priorities.get((long) (100_000 / 256) << 32));
            assertEquals(-1, NativeCubeGenerator.lodDistance());
        }
    }

    @Test
    void closesWhileCallsWaitForTilesAndLeavesTheTerrainRunning() throws Exception {
        try (Tiles tiles = new Tiles(80); CubeWorld w = CubeWorld.create(-384, 640, 0, null); NativeCubeGenerator g = tiles.generator(calls)) {
            tiles.late = true;
            CubeLod lod = lod(w, g, 2);
            assertTrue(tick(lod, () -> !tiles.open.isEmpty()));
            assertFalse(lod.stats().idle(), "still wanted");
            long began = System.nanoTime();
            calls.close();
            lod.close();
            assertTrue(System.nanoTime() - began < 2_000_000_000L, "waited for a tile that never comes");
            // Another user of the same terrain, waiting for the same tile, gets it.
            CompletableFuture<Integer> other = CompletableFuture.supplyAsync(() -> {
                int[] h = new int[1];
                g.sampleColumns(5, 5, 1, 1, false, h, null, null, null);
                return h[0];
            });
            for (int i = 0; i < 1000 && !tiles.open.containsKey(0L); i++) Thread.sleep(2);
            Thread.sleep(20);
            assertFalse(other.isDone());
            tiles.open.forEach((key, tile) -> tile.complete(tiles.tile((int) (key >> 32), (int) (long) key)));
            assertEquals(80, other.join());
            // And a new far terrain of it works again.
            tiles.late = false;
            calls.open();
            try (CubeLod next = lod(w, g, 2)) {
                assertTrue(tick(next, () -> next.stats().idle() && next.stats().fallbackFootprints() == 0));
            }
        }
    }

    @Test
    void aFailingServiceIsAskedAgain() throws Exception {
        try (Tiles tiles = new Tiles(80); CubeWorld w = CubeWorld.create(-384, 640, 0, null); NativeCubeGenerator g = tiles.generator(calls);
             CubeLod lod = lod(w, g, 2)) {
            tiles.failing = true;
            assertTrue(tick(lod, () -> lod.stats().gridsFailing() > 0));
            tiles.failing = false;
            assertTrue(tick(lod, () -> lod.stats().gridsFailing() == 0 && lod.stats().idle() && lod.stats().fallbackFootprints() == 0));
        }
    }
}
