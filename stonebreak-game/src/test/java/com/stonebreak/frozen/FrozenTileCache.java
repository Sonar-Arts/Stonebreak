package com.stonebreak.frozen;

import com.stonebreak.world.generation.diffusion.TileRequestCancelledException;
import com.stonebreak.world.generation.diffusion.TGMPipeException;
import com.stonebreak.world.generation.ClimateLayout;
import com.stonebreak.world.generation.HeightCurveVersion;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 *
 * Tile cache in front of the {@link FrozenTerrainPipe} for one seed and level of detail: buckets
 * coordinates into tiles ({@code Math.floorDiv}, so negative coordinates land in the right tile),
 * shares one request among every thread that lands on the same tile, and bounds memory with LRU
 * eviction over resolved tiles. Failures are never cached — the next probe asks again.
 *
 * <p>Closing it withdraws every request still in flight: the service drops them if it has not
 * started them, and their waiters get {@link TileRequestCancelledException}.
 *
 * <p>Work that can wait (the far terrain) runs under {@link #deferred}, which asks for
 * its tiles at a less urgent priority. When urgent work later lands on a tile still queued that
 * way, the cache asks again at the urgent priority — the service moves the queued job up — so a
 * chunk the player needs never waits behind the horizon.
 */
public class FrozenTileCache implements FrozenTileSource, AutoCloseable {

    /** Where tiles come from: FrozenTerrainPipe in production, a stub in tests. */
    @FunctionalInterface
    public interface TileFetcher {
        CompletableFuture<FrozenTile> fetch(long seed, int tileX, int tileZ, int lod, int priority);
    }

    private record TileKey(int tileX, int tileZ) {}

    /** A tile request and the most urgent priority it has been asked for at. */
    private record Pending(CompletableFuture<FrozenTile> future, int priority) {}

    /** How the current thread's work asks for tiles ({@link #deferred}): how urgent, and until when it waits. */
    private record Deferral(int priority, CompletableFuture<?> until) {}

    private static final ThreadLocal<Deferral> DEFERRAL = new ThreadLocal<>();

    private final TileFetcher fetcher;
    private final long seed;
    private final int lod;
    private final int priority;
    private final int tileSize;
    private volatile int maxCachedTiles;
    private final ConcurrentHashMap<TileKey, Pending> tiles = new ConcurrentHashMap<>();
    private final LinkedHashMap<TileKey, Boolean> lru = new LinkedHashMap<>(16, 0.75f, true);
    /** Recently evicted keys (guarded by lruLock): a miss on one of them is a thrash miss. */
    private final java.util.LinkedHashSet<TileKey> ghosts = new java.util.LinkedHashSet<>();
    /** Adaptive growth ceiling (0 = fixed size): each thrash miss grows the cache by {@link #GROW_STEP} up to it. */
    private volatile int growLimit;
    public static final int GROW_STEP = 4;
    private final Object lruLock = new Object();
    private volatile boolean closed;

    /**
     * Full-detail tiles for the chunks of a world at {@code scale} with the climate {@code layout}, created with the
     * height curve {@code curve} (null = {@link HeightCurveVersion#CURRENT}; a saved world passes its own).
     */
    public FrozenTileCache(long seed, FrozenDaedalusPreset scale, ClimateLayout layout, HeightCurveVersion curve) {
        this(seed, 1, FrozenTerrainPipe.PRIORITY_WORLD, scale, layout, curve);
    }

    /**
     * @param lod world blocks per sample (a power of two). Above 1, every coordinate given or
     *            returned is in SAMPLE units (world blocks / lod): the terrain mapper zoomed out.
     */
    public FrozenTileCache(long seed, int lod, int priority) {
        this(seed, lod, priority, FrozenDaedalusPreset.ONE_TO_FOUR);
    }

    /** {@link #FrozenTileCache(long, int, int)} built at {@code scale}: its blocks, height curve and cache. */
    public FrozenTileCache(long seed, int lod, int priority, FrozenDaedalusPreset scale) {
        this(seed, lod, priority, scale, ClimateLayout.DEFAULT);
    }

    /**
     * {@link #FrozenTileCache(long, int, int, FrozenDaedalusPreset)} for a world with the climate {@code layout}
     * (its own handshake world, so its tiles never mix with another layout's).
     */
    public FrozenTileCache(long seed, int lod, int priority, FrozenDaedalusPreset scale, ClimateLayout layout) {
        this(seed, lod, priority, scale, layout, null);
    }

    /** {@link #FrozenTileCache(long, int, int, FrozenDaedalusPreset, ClimateLayout)} with the height curve {@code curve}. */
    public FrozenTileCache(long seed, int lod, int priority, FrozenDaedalusPreset scale, ClimateLayout layout,
                              HeightCurveVersion curve) {
        this(seed, lod, priority, scale, layout, curve, Integer.getInteger("stonebreak.tgmpipe.maxCachedTiles", 64));
    }

    /** {@link #FrozenTileCache(long, int, int, FrozenDaedalusPreset, ClimateLayout, HeightCurveVersion)} keeping at
     *  most {@code maxCachedTiles} resolved tiles (the coarse-LOD caches keep fewer: their tiles cover lod^2 more). */
    public FrozenTileCache(long seed, int lod, int priority, FrozenDaedalusPreset scale, ClimateLayout layout,
                              HeightCurveVersion curve, int maxCachedTiles) {
        this((s, x, z, l, p) -> FrozenTerrainPipe.getInstance().requestTile(s, x, z, l, p, scale, layout, curve), seed, lod,
                priority, FrozenDaedalusScale.TILE_SIZE_BLOCKS, maxCachedTiles);
    }

    public FrozenTileCache(TileFetcher fetcher, long seed, int lod, int priority, int tileSize, int maxCachedTiles) {
        if (lod < 1 || Integer.bitCount(lod) != 1) {
            throw new IllegalArgumentException("lod must be a power of two, got " + lod);
        }
        this.fetcher = fetcher;
        this.seed = seed;
        this.lod = lod;
        this.priority = priority;
        this.tileSize = tileSize;
        this.maxCachedTiles = maxCachedTiles;
    }

    @Override
    public FrozenTile getTile(int worldX, int worldZ) {
        try {
            CompletableFuture<FrozenTile> tile = getTileAsync(worldX, worldZ);
            Deferral d = DEFERRAL.get();
            if (d != null && d.until() != null && !tile.isDone()) {
                CompletableFuture.anyOf(tile, d.until()).join();
            }
            return tile.join();
        } catch (CompletionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            throw new TGMPipeException("failed to fetch tile for (" + worldX + "," + worldZ + ")", cause);
        }
    }

    public CompletableFuture<FrozenTile> getTileAsync(int worldX, int worldZ) {
        if (closed) {
            return CompletableFuture.failedFuture(new TileRequestCancelledException("tile cache is closed"));
        }
        int want = effectivePriority();
        TileKey key = new TileKey(Math.floorDiv(worldX, tileSize), Math.floorDiv(worldZ, tileSize));
        Pending pending = tiles.computeIfAbsent(key, k -> {
            noteMiss(k);
            return new Pending(fetcher.fetch(seed, k.tileX(), k.tileZ(), lod, want), want);
        });
        if (want < pending.priority() && !pending.future().isDone()) {
            expedite(key, pending, want);
        }
        CompletableFuture<FrozenTile> future = pending.future();
        future.whenComplete((tile, err) -> {
            if (err != null) {
                tiles.computeIfPresent(key, (k, p) -> p.future() == future ? null : p);
            } else {
                touch(key);
            }
        });
        if (closed) {
            withdraw(); // raced close(): don't leave this one running for nobody
        }
        return future;
    }

    /**
     * Runs {@code work} with every tile it misses requested at {@code priority} or later — never
     * sooner than a cache's own priority. For work that can wait behind chunk generation.
     */
    public static <T> T deferred(int priority, Supplier<T> work) {
        return deferred(priority, null, work);
    }

    /** ... giving up its wait for a tile when {@code until} (nullable) fails, with that failure. The tile still comes. */
    public static <T> T deferred(int priority, CompletableFuture<?> until, Supplier<T> work) {
        Deferral outer = DEFERRAL.get();
        DEFERRAL.set(new Deferral(priority, until));
        try {
            return work.get();
        } finally {
            if (outer == null) {
                DEFERRAL.remove();
            } else {
                DEFERRAL.set(outer);
            }
        }
    }

    private int effectivePriority() {
        Deferral d = DEFERRAL.get();
        return d == null ? priority : Math.max(priority, d.priority());
    }

    /**
     * Asks again for a tile still queued at a less urgent priority. The service keeps one job per
     * tile and moves it up for the new request; whichever answer lands first completes the
     * shared future, so nobody already waiting on it has to re-ask.
     */
    private void expedite(TileKey key, Pending pending, int want) {
        if (!tiles.replace(key, pending, new Pending(pending.future(), want))) {
            return; // someone else already expedited, completed or evicted it
        }
        fetcher.fetch(seed, key.tileX(), key.tileZ(), lod, want).whenComplete((tile, err) -> {
            if (err == null) {
                pending.future().complete(tile);
            }
        });
    }

    private void touch(TileKey key) {
        java.util.List<TileKey> evicted = null;
        synchronized (lruLock) {
            lru.put(key, Boolean.TRUE);
            Iterator<Map.Entry<TileKey, Boolean>> it = lru.entrySet().iterator();
            while (lru.size() > maxCachedTiles && it.hasNext()) {   // a loop: the limit may have just shrunk
                TileKey k = it.next().getKey();
                if (k.equals(key)) continue;
                it.remove();
                if (evicted == null) evicted = new java.util.ArrayList<>(1);
                evicted.add(k);
                if (growLimit > 0) {
                    ghosts.add(k);
                }
            }
            if (ghosts.size() > 2 * maxCachedTiles) {
                Iterator<TileKey> g = ghosts.iterator();
                for (int drop = ghosts.size() - 2 * maxCachedTiles; drop > 0 && g.hasNext(); drop--) {
                    g.next();
                    g.remove();
                }
            }
        }
        if (evicted != null) {
            evicted.forEach(tiles::remove);
        }
    }

    /**
     * Resizes the cache (2026-11-20): the tiles a sweep over the area its users cover needs at once. Below that an LRU
     * misses on nearly every request (the far terrain sweeps round the player nearest-first, cube generation spirals):
     * a 64-tile lod-1 cache under an Ultra ring re-read ~100 tiles per second from the disk tile cache, ~190 MB/s of
     * fresh tile arrays. Shrinking evicts the least recent tiles on the next insertion.
     */
    public void setMaxCachedTiles(int tiles) {
        this.maxCachedTiles = Math.max(1, tiles);
    }

    /**
     * Lets the cache grow by itself, up to {@code limit} tiles (0 = fixed size): a request for a tile it evicted
     * recently (it remembers twice its size of evicted keys) means the working set is larger than the cache, so it
     * grows by {@link #GROW_STEP}. Measured 2026-11-20: a ring-sized lod-1 cache still re-read every tile ~19 times
     * when the far terrain's nearest-first sweep and cube generation interleaved; with room for the real working set every
     * tile was read once.
     */
    public void setGrowLimit(int limit) {
        this.growLimit = Math.max(0, limit);
        if (limit <= 0) {
            synchronized (lruLock) {
                ghosts.clear();
            }
        }
    }

    private void noteMiss(TileKey key) {
        int limit = growLimit;
        if (limit <= 0) {
            return;
        }
        synchronized (lruLock) {
            if (ghosts.remove(key) && maxCachedTiles < limit) {
                maxCachedTiles = Math.min(limit, maxCachedTiles + GROW_STEP);
            }
        }
    }

    public int maxCachedTiles() {
        return maxCachedTiles;
    }

    private void withdraw() {
        TileRequestCancelledException cancelled = new TileRequestCancelledException("tile cache closed");
        tiles.values().forEach(p -> p.future().completeExceptionally(cancelled));
        tiles.clear();
    }

    @Override
    public void close() {
        closed = true;
        withdraw();
    }
}
