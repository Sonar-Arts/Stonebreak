package com.stonebreak.world.generation.diffusion;

import org.junit.jupiter.api.Test;

import java.lang.foreign.MemorySegment;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises the bucketing of the tiles in memory ({@code sbg_tiles}, which {@link DiffusionTileCache} is the shell of), in-flight de-dup, failure eviction and
 * close-to-withdraw against a stub fetcher (never touches TGMPipe).
 */
class DiffusionTileCacheTest {

    private static final int TILE = 16;

    private static MemorySegment stubTile(int tileX, int tileZ) {
        short[] w = new short[TILE * TILE];
        java.util.Arrays.fill(w, TerrainTile.NO_WATER);
        return NativeTiles.tile(tileX, tileZ, tileX * TILE, tileZ * TILE, TILE, TILE, null, new short[TILE * TILE], new short[TILE * TILE], w);
    }

    private static NativeTiles cache(NativeTiles.Fetcher fetcher) {
        return new NativeTiles(fetcher, 7L, 1, 0, TILE, 8);
    }

    @Test
    void dedupesRequestsForTheSameTile() {
        AtomicInteger fetchCount = new AtomicInteger();
        NativeTiles cache = cache((seed, x, z, lod, prio) -> {
            fetchCount.incrementAndGet();
            return CompletableFuture.completedFuture(stubTile(x, z));
        });

        long a = cache.get(3, 3);
        long b = cache.get(10, 10); // same tile (0,0)
        long c = cache.get(20, 20); // tile (1,1)

        assertEquals(a, b);
        assertNotEquals(a, c);
        assertEquals(2, fetchCount.get());
    }

    @Test
    void doesNotCacheFailures() {
        AtomicInteger fetchCount = new AtomicInteger();
        NativeTiles cache = cache((seed, x, z, lod, prio) -> fetchCount.incrementAndGet() == 1
                ? CompletableFuture.failedFuture(new TGMPipeException("boom"))
                : CompletableFuture.completedFuture(stubTile(x, z)));

        assertThrows(TGMPipeException.class, () -> cache.get(0, 0));
        cache.get(0, 0); // the failure was not cached — this asked again
        assertEquals(2, fetchCount.get());
    }

    @Test
    void bucketsCoordinatesWithFloorDivAndPassesSeedLodAndPriority() {
        List<long[]> asked = new CopyOnWriteArrayList<>();
        NativeTiles cache = new NativeTiles((seed, x, z, lod, prio) -> {
            asked.add(new long[] {seed, x, z, lod, prio});
            return CompletableFuture.completedFuture(stubTile(x, z));
        }, 42L, 8, 1, TILE, 8);

        // -1 truncates to tile 0 with plain integer division; floorDiv must put it in tile -1.
        cache.get(-1, -1);

        assertEquals(1, asked.size());
        assertArrayEquals(new long[] {42L, -1, -1, 8, 1}, asked.get(0));
    }

    @Test
    void aSweepLargerThanTheCacheMissesEverywhereAndResizingStopsIt() {
        // The 2026-11-20 thrash: a ring sweep over more tiles than the LRU holds misses on every request.
        AtomicInteger fetches = new AtomicInteger();
        NativeTiles cache = cache((seed, x, z, lod, prio) -> {
            fetches.incrementAndGet();
            return CompletableFuture.completedFuture(stubTile(x, z));
        });
        Runnable sweep = () -> {
            for (int t = 0; t < 12; t++) {
                cache.get(t * TILE, 0);
            }
        };
        sweep.run();
        sweep.run();
        assertEquals(24, fetches.get(), "12 tiles through an 8-tile LRU in order: every request misses");

        cache.keep(16);
        fetches.set(0);
        sweep.run();
        sweep.run();
        assertTrue(fetches.get() <= 12, "sized to the sweep: the second pass hits, got " + fetches.get());
        sweep.run();
        assertEquals(16, cache.kept());
    }

    @Test
    void thrashMissesGrowTheCacheToTheWorkingSetButNoFurtherThanItsLimit() {
        AtomicInteger fetches = new AtomicInteger();
        NativeTiles cache = cache((seed, x, z, lod, prio) -> {
            fetches.incrementAndGet();
            return CompletableFuture.completedFuture(stubTile(x, z));
        });
        cache.grow(20);
        Runnable sweep = () -> {
            for (int t = 0; t < 12; t++) {
                cache.get(t * TILE, 0);
            }
        };
        for (int i = 0; i < 4; i++) {
            sweep.run();   // each pass re-asks for tiles it just evicted: the cache grows
        }
        fetches.set(0);
        sweep.run();
        assertEquals(0, fetches.get(), "grown to the 12-tile sweep: no more misses");
        assertTrue(cache.kept() >= 12 && cache.kept() <= 20, "size " + cache.kept());

        for (int pass = 0; pass < 20; pass++) {   // a 40-tile sweep: grows to the limit, never past it
            for (int t = 0; t < 40; t++) {
                cache.get(t * TILE, TILE);
            }
        }
        assertEquals(20, cache.kept());
    }

    @Test
    void aFixedSizeCacheNeverGrows() {
        NativeTiles cache = cache((seed, x, z, lod, prio) -> CompletableFuture.completedFuture(stubTile(x, z)));
        for (int pass = 0; pass < 5; pass++) {
            for (int t = 0; t < 12; t++) {
                cache.get(t * TILE, 0);
            }
        }
        assertEquals(8, cache.kept());
    }

    @Test
    void shrinkingTheCacheEvictsTheLeastRecentTiles() {
        AtomicInteger fetches = new AtomicInteger();
        NativeTiles cache = cache((seed, x, z, lod, prio) -> {
            fetches.incrementAndGet();
            return CompletableFuture.completedFuture(stubTile(x, z));
        });
        for (int t = 0; t < 8; t++) {
            cache.get(t * TILE, 0);
        }
        cache.keep(2);
        cache.get(8 * TILE, 0);   // the next insertion trims down to 2: tiles 7 and 8 stay
        fetches.set(0);
        cache.get(7 * TILE, 0);
        cache.get(8 * TILE, 0);
        assertEquals(0, fetches.get(), "the most recent tiles stayed");
        cache.get(0, 0);
        assertEquals(1, fetches.get(), "the oldest was evicted");
    }

    @Test
    void closingWithdrawsRequestsStillInFlight() {
        CompletableFuture<MemorySegment> never = new CompletableFuture<>();
        NativeTiles cache = cache((seed, x, z, lod, prio) -> never);
        CompletableFuture<Long> waiting = cache.ask(0, 0);

        cache.stop();

        assertTrue(never.isCompletedExceptionally(), "the service request must be withdrawn");
        assertThrows(TileRequestCancelledException.class, () -> cache.get(5, 5));
        assertTrue(waiting.isCompletedExceptionally());
    }

    @Test
    void deferredWorkAsksAtItsOwnPriorityButNeverSoonerThanTheCache() {
        List<Integer> asked = new CopyOnWriteArrayList<>();
        NativeTiles.Fetcher fetcher = (seed, x, z, lod, prio) -> {
            asked.add(prio);
            return CompletableFuture.completedFuture(stubTile(x, z));
        };
        NativeTiles world = new NativeTiles(fetcher, 7L, 1, 0, TILE, 8);
        NativeTiles preview = new NativeTiles(fetcher, 7L, 1, 2, TILE, 8);

        DiffusionTileCache.deferred(1, () -> world.get(0, 0));
        DiffusionTileCache.deferred(1, () -> preview.get(0, 0));
        world.get(100, 100); // outside deferred(): the cache's own priority again

        assertEquals(List.of(1, 2, 0), asked);
    }

    /**
     * The far terrain queues a tile at its low priority; then the player walks up and a chunk needs the
     * same tile. The chunk must not wait out the LOD queue: the cache asks again at the urgent
     * priority (the service moves its one job up), and the first answer serves everyone.
     */
    @Test
    void urgentWorkExpeditesATileQueuedAtALowerPriority() {
        List<CompletableFuture<MemorySegment>> requests = new CopyOnWriteArrayList<>();
        List<Integer> priorities = new CopyOnWriteArrayList<>();
        NativeTiles cache = cache((seed, x, z, lod, prio) -> {
            CompletableFuture<MemorySegment> f = new CompletableFuture<>();
            requests.add(f);
            priorities.add(prio);
            return f;
        });

        CompletableFuture<Long> lodWait = DiffusionTileCache.deferred(1, () -> cache.ask(3, 3));
        CompletableFuture<Long> chunkWait = cache.ask(5, 5);
        cache.ask(6, 6); // already expedited: no third request

        assertEquals(List.of(1, 0), priorities);
        MemorySegment tile = stubTile(0, 0);
        requests.get(1).complete(tile); // the urgent answer lands first
        assertEquals(tile.address(), lodWait.join());
        assertEquals(tile.address(), chunkWait.join());

        DiffusionTileCache.deferred(1, () -> cache.get(4, 4)); // resolved: nothing to expedite
        assertEquals(2, priorities.size());
    }
}
