package com.stonebreak.world.generation.diffusion;

import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.frozen.FrozenTile;
import com.stonebreak.frozen.FrozenTileCache;
import org.junit.jupiter.api.Test;

import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The tiles in memory against the Java that kept them: one script of questions, answers, failures, urgent and patient work, changed sizes and closing
 * is played on both, and both must ask the pipeline for the same tiles in the same order and give everybody the same answer.
 */
class TileCacheParityTest {

    private static final int SIZE = 16;

    /** One of the two, as the script sees it. Tiles are told apart by their number. */
    private interface Side {
        CompletableFuture<Object> ask(int x, int z, int priority);

        void answer(int fetch, boolean well);

        void keep(int n);

        void grow(int n);

        int kept();

        void close();

        List<String> fetched();

        boolean open(int fetch);
    }

    private static final class Old implements Side {
        final List<String> fetched = new ArrayList<>();
        final List<CompletableFuture<FrozenTile>> fetches = new ArrayList<>();
        final boolean late;
        final FrozenTileCache cache;

        Old(boolean late, int lod, int priority, int keep) {
            this.late = late;
            cache = new FrozenTileCache((seed, x, z, l, p) -> {
                fetched.add(seed + " " + x + " " + z + " " + l + " " + p);
                CompletableFuture<FrozenTile> f = new CompletableFuture<>();
                fetches.add(f);
                if (!late) answer(fetches.size() - 1, true);
                return f;
            }, -9L, lod, priority, SIZE, keep);
        }

        @Override
        public CompletableFuture<Object> ask(int x, int z, int priority) {
            CompletableFuture<FrozenTile> f = priority < 0 ? cache.getTileAsync(x, z) : FrozenTileCache.deferred(priority, () -> cache.getTileAsync(x, z));
            return f.thenApply(t -> "tile " + t.tileX());
        }

        @Override
        public void answer(int fetch, boolean well) {
            if (well) fetches.get(fetch).complete(new FrozenTile(fetch, 0, 0, 0, 1, 1, 1, 1, new short[1], new short[1], new short[1]));
            else fetches.get(fetch).completeExceptionally(new TGMPipeException("no tile " + fetch));
        }

        @Override public void keep(int n) { cache.setMaxCachedTiles(n); }
        @Override public void grow(int n) { cache.setGrowLimit(n); }
        @Override public int kept() { return cache.maxCachedTiles(); }
        @Override public void close() { cache.close(); }
        @Override public List<String> fetched() { return fetched; }
        @Override public boolean open(int fetch) { return !fetches.get(fetch).isDone(); }
    }

    private static final class Now implements Side, AutoCloseable {
        final List<String> fetched = new ArrayList<>();
        final List<CompletableFuture<MemorySegment>> fetches = new ArrayList<>();
        final List<MemorySegment> made = new ArrayList<>();
        final boolean late;
        final NativeTiles cache;

        Now(boolean late, int lod, int priority, int keep) {
            this.late = late;
            cache = new NativeTiles((seed, x, z, l, p) -> {
                fetched.add(seed + " " + x + " " + z + " " + l + " " + p);
                CompletableFuture<MemorySegment> f = new CompletableFuture<>();
                fetches.add(f);
                if (!late) answer(fetches.size() - 1, true);
                return f;
            }, -9L, lod, priority, SIZE, keep);
        }

        @Override
        public CompletableFuture<Object> ask(int x, int z, int priority) {
            if (priority >= 0) TerrainModelAbi.sbg_tiles_defer(priority);
            try {
                return cache.ask(x, z).thenApply(t -> {
                    for (int i = 0; i < made.size(); i++) if (made.get(i).address() == t) return "tile " + made.get(i).reinterpret(4).get(java.lang.foreign.ValueLayout.JAVA_INT, 0);
                    return "another tile";
                });
            } finally {
                if (priority >= 0) TerrainModelAbi.sbg_tiles_defer_end();
            }
        }

        @Override
        public void answer(int fetch, boolean well) {
            if (well) {
                MemorySegment t = NativeTiles.tile(fetch, 0, 0, 0, 1, 1, null, new short[1], new short[1], new short[1]);
                made.add(TerrainModelAbi.sbg_tile_keep(t));   // so that no two have one address
                fetches.get(fetch).complete(t);
            } else {
                fetches.get(fetch).completeExceptionally(new TGMPipeException("no tile " + fetch));
            }
        }

        @Override public void keep(int n) { TerrainModelAbi.sbg_tiles_keep(cache.tiles, n); }
        @Override public void grow(int n) { TerrainModelAbi.sbg_tiles_grow(cache.tiles, n); }
        @Override public int kept() { return cache.kept(); }
        @Override public List<String> fetched() { return fetched; }
        @Override public boolean open(int fetch) { return !fetches.get(fetch).isDone(); }
        @Override public void close() { cache.stop(); }

        void free() {
            cache.close();
            made.forEach(TerrainModelAbi::sbg_tile_release);
        }
    }

    private static String said(CompletableFuture<Object> f) {
        if (!f.isDone()) return "waiting";
        try {
            return f.join().toString();
        } catch (java.util.concurrent.CompletionException e) {
            return e.getCause().getClass().getSimpleName() + ": " + e.getCause().getMessage();
        }
    }

    @Test
    void oneScriptForBoth() {
        int expedited = 0, failures = 0, cancelled = 0, grown = 0, dropped = 0;
        for (int round = 0; round < 250; round++) {
            SplittableRandom r = new SplittableRandom(round);
            boolean late = r.nextInt(4) != 0;
            int lod = 1 << r.nextInt(4), priority = r.nextInt(3), keep = 1 + r.nextInt(8), span = 2 + r.nextInt(10);
            Old old = new Old(late, lod, priority, keep);
            Now now = new Now(late, lod, priority, keep);
            List<CompletableFuture<Object>> was = new ArrayList<>(), is = new ArrayList<>();
            for (int step = 0; step < 150; step++) {
                String at = "round " + round + " step " + step;
                switch (r.nextInt(20)) {
                    case 0 -> {
                        int n = r.nextInt(-1, 12);
                        old.keep(n);
                        now.keep(n);
                    }
                    case 1 -> {
                        int n = r.nextInt(-2, 20);
                        old.grow(n);
                        now.grow(n);
                    }
                    case 2, 3, 4, 5, 6, 7, 8 -> {
                        List<Integer> open = new ArrayList<>();
                        for (int i = 0; i < old.fetches.size(); i++) if (old.open(i)) open.add(i);
                        if (open.isEmpty()) continue;
                        int i = open.get(r.nextInt(open.size()));
                        boolean well = r.nextInt(6) != 0;
                        if (!well) failures++;
                        old.answer(i, well);
                        if (now.open(i)) now.answer(i, well);
                    }
                    case 9 -> {
                        if (step < 120 || round % 3 != 0) continue;
                        old.close();
                        now.close();
                    }
                    default -> {
                        int x = (r.nextInt(span) - span / 2) * SIZE + r.nextInt(SIZE), z = r.nextInt(2) * SIZE - 1, p = r.nextInt(-3, 6);
                        int before = old.fetched.size();
                        was.add(old.ask(x, z, p));
                        is.add(now.ask(x, z, p));
                        if (old.fetched.size() > before && old.fetched.subList(0, before).stream().anyMatch(f -> f.startsWith(old.fetched.get(before).substring(0,
                            old.fetched.get(before).lastIndexOf(' ') + 1)))) expedited++;
                    }
                }
                assertEquals(old.fetched, now.fetched, at);
                assertEquals(old.kept(), now.kept(), at);
                for (int i = 0; i < was.size(); i++) assertEquals(said(was.get(i)), said(is.get(i)), at + " question " + i);
                if (old.kept() > keep) grown++;
            }
            for (CompletableFuture<Object> f : was) if (said(f).startsWith("TileRequestCancelled")) cancelled++;
            dropped += old.fetched.size() - (int) old.fetched.stream().distinct().count();
            now.free();
        }
        assertTrue(expedited > 200 && failures > 200 && cancelled > 50 && grown > 200 && dropped > 200,
            expedited + " asked for again, " + failures + " failures, " + cancelled + " cancelled, " + grown + " grown, " + dropped + " dropped");
    }

    @Test
    void whatIsNoCacheIsRefused() {
        for (int lod : new int[] {0, -1, 3, 6}) {
            String why = assertThrows(IllegalArgumentException.class, () -> new Old(false, lod, 0, 4)).getMessage();
            assertEquals(why, assertThrows(IllegalArgumentException.class, () -> new Now(false, lod, 0, 4)).getMessage());
        }
    }
}
