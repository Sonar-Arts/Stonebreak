package com.stonebreak.world.fastlod;

import com.openmason.engine.voxel.mms.mmsCore.MmsVertexFormat;
import com.stonebreak.rendering.gameWorld.fastlod.FastLodRegionBatcher;

import com.openmason.engine.voxel.mms.mmsCore.MmsMeshData;
import com.openmason.engine.voxel.mms.mmsCore.MmsRenderableHandle;
import com.stonebreak.rendering.textures.BlockTextureArray;
import com.stonebreak.world.generation.TerrainGenerator;
import com.stonebreak.world.operations.WorldConfiguration;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/**
 * Orchestrates the Fast LOD system: schedules per-level coarse chunk sampling
 * on worker threads, batches GPU uploads on the render thread, and evicts
 * entries whose band no longer matches the player's position.
 *
 * <p>Successor to the single-level {@code LodManager}. Differences:
 * <ul>
 *   <li>Nodes are keyed by {@link FastLodKey} so the same chunk column can
 *       transition between detail levels as the player moves without ever
 *       flickering — eviction and scheduling both run off the key.</li>
 *   <li>Generated samples are optionally cached in a {@link FastLodStore}
 *       keyed by the same triple. The store is looked up before hitting the
 *       terrain system, so re-entering a previously visited ring is a pure
 *       blob read.</li>
 * </ul>
 *
 * <p>Threading contract (unchanged from the legacy manager):
 * <ul>
 *   <li>{@link #updateRing} runs on the logic thread.</li>
 *   <li>{@link #applyGLUpdates} and {@link #visibleHandles} run on the GL thread.</li>
 *   <li>Worker threads only touch the deterministic terrain system and the
 *       store; no GL calls happen off the render thread.</li>
 * </ul>
 */
public final class FastLodManager {

    private static final int MAX_SCHEDULES_PER_TICK = 256;
    /**
     * Queue depth allowed behind the worker pool, as a multiple of the worker count.
     * Deep enough that no worker ever idles waiting for the next ring tick; shallow
     * enough that the newest, nearest work starts within a few node builds.
     */
    private static final int IN_FLIGHT_PER_WORKER = 8;
    /** Floor for the above on very small worker pools (and in tests). */
    private static final int MIN_IN_FLIGHT = 64;
    private static final int MAX_UPLOADS_PER_FRAME  = 48;
    private static final int MAX_CLEANUPS_PER_FRAME = 48;
    /** Cap spent on GPU upload work per frame; prevents bursts from spiking frame time. */
    private static final long UPLOAD_BUDGET_NANOS = 3_000_000L; // 3 ms
    /**
     * Wait before a node whose sample failed is tried again, doubling per consecutive failure up
     * to {@link #MAX_RETRY_BACKOFF_NANOS}. A deterministic noise sampler never failed, so failures
     * used to be retried on the very next tick; a model-backed one fails for as long as its
     * service is down, and every frame re-submitted a full queue of doomed nodes and logged each.
     */
    static final long RETRY_BACKOFF_NANOS = TimeUnit.SECONDS.toNanos(2);
    private static final long MAX_RETRY_BACKOFF_NANOS = TimeUnit.SECONDS.toNanos(60);
    /** At most one failure line per this interval; the rest are counted into it. */
    private static final long FAILURE_LOG_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(10);

    private final WorldConfiguration config;
    private final FastLodSampler sampler;
    /** The terrain sampled: told the ring's geometry whenever it changes (tile cache sizing). */
    private final com.stonebreak.world.generation.TerrainGenerator terrain;
    private long lastRingSignature = Long.MIN_VALUE;
    private final FastLodMesher mesher;
    private final ExecutorService executor;
    private final FastLodStore store;   // may be null when persistence is disabled
    private final Uploader uploader;
    private final long uploadBudgetNanos;
    /** Cap on {@link #inFlight}; see {@link #IN_FLIGHT_PER_WORKER}. */
    private final int maxInFlight;

    /** GL upload seam — injectable so manager bookkeeping is testable headlessly. */
    interface Uploader {
        MmsRenderableHandle upload(MmsMeshData mesh);
    }

    /**
     * Optional shared-arena upload seam, supplied per-frame by the render side
     * (the {@code FastLodRegionBatcher}). When present and the mesh qualifies
     * (packed, u16), nodes upload into region arenas and draw via multidraw
     * batches; otherwise the legacy per-node {@link Uploader} path is used.
     */
    public interface RegionUploader {
        com.openmason.engine.voxel.mms.mmsRegion.MmsRegionMeshHandle upload(
                boolean water, int chunkX, int chunkZ, MmsMeshData mesh,
                float minY, float maxY);
    }

    private final Set<FastLodKey> inFlight = ConcurrentHashMap.newKeySet();
    private final Queue<Ready> readyToUpload = new ConcurrentLinkedQueue<>();
    private final Map<FastLodKey, Entry> handles = new ConcurrentHashMap<>();
    /** The same nodes by region, for the render pass; changed wherever {@link #handles} is. */
    private final NodeGroups groups = new NodeGroups();
    private final Queue<AutoCloseable> cleanupQueue = new ConcurrentLinkedQueue<>();
    /** Columns that have the node at the listed key already resident — used to avoid double-scheduling. */
    private final LongKeyMap<FastLodKey> residentByColumn = new LongKeyMap<>(4096);   // no Long boxing per lookup
    /** newKey → previous resident key at that column; retires the old handle only once the new one has uploaded. */
    private final Map<FastLodKey, FastLodKey> pendingSupersede = new ConcurrentHashMap<>();

    /** A node whose last sample failed: when it may be tried again, and how many times it has failed in a row. */
    private record Backoff(long retryAtNanos, int failures) {}
    private final Map<FastLodKey, Backoff> backoff = new ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicLong lastFailureLogNanos = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicInteger unloggedFailures = new java.util.concurrent.atomic.AtomicInteger();
    /** Monotonic clock for retry backoff; a test seam. */
    java.util.function.LongSupplier clock = System::nanoTime;

    private volatile boolean shutdown = false;
    /** The rendered world's octree LOD (closed with this manager), or null. */
    private volatile OctreeLod octree;
    /**
     * Player chunk column from the most recent {@link #updateRing} tick,
     * packed via {@link #packColumn}. Lets the upload path re-validate a
     * finished mesh against the CURRENT ring instead of blindly uploading
     * work for a column the player has already left (fast-travel churn).
     */
    private volatile long lastPlayerColumn = packColumn(0, 0);

    // Ring-scan gate (logic thread only). Once a scan finds nothing to schedule
    // and nothing held as hole cover, rescanning the same ring is pure overhead —
    // measured at 0.5 ms/frame at LOD distance 48 and 2.3 ms at 128 with the
    // player standing still. Skipped until the column, a setting, or pending
    // work says otherwise.
    private long scannedColumn = Long.MIN_VALUE;
    private int scannedInner = -1;
    private int scannedRange = -1;
    private FastLodQuality scannedQuality;
    private volatile boolean ringSettled;

    /** The last ring scan found nothing left to build, upload or retry. */
    public boolean isSettled() {
        return ringSettled;
    }

    public FastLodManager(WorldConfiguration config,
                          TerrainGenerator terrain,
                          BlockTextureArray textureArray,
                          FastLodStore store) {
        this(config, terrain, textureArray, store,
            Executors.newFixedThreadPool(config.getChunkBuildThreads(),
                new ThreadFactory() {
                    private int i = 0;
                    @Override public Thread newThread(Runnable r) {
                        Thread t = new Thread(r, "FastLod-Worker-" + i++);
                        t.setDaemon(true);
                        t.setPriority(Thread.NORM_PRIORITY - 1);
                        return t;
                    }
                }),
            MmsRenderableHandle::upload);
    }

    /** Test seam: injectable executor (e.g. same-thread) and GL-free uploader. */
    FastLodManager(WorldConfiguration config,
                   TerrainGenerator terrain,
                   BlockTextureArray textureArray,
                   FastLodStore store,
                   ExecutorService executor,
                   Uploader uploader) {
        this(config, terrain, textureArray, store, executor, uploader, UPLOAD_BUDGET_NANOS);
    }

    /**
     * As above, with the per-frame upload time budget also injectable. A headless test
     * measures only CPU-side mesh packing against a mocked, instant-return uploader — no
     * real GPU cost at all — so the production 3ms budget (sized for real upload work) can
     * trip on nothing but cold-JIT interpreter overhead on the very first mesh. A large
     * budget here removes that wall-clock noise from otherwise-deterministic bookkeeping
     * assertions without changing the real per-frame budget used in production.
     */
    FastLodManager(WorldConfiguration config,
                   TerrainGenerator terrain,
                   BlockTextureArray textureArray,
                   FastLodStore store,
                   ExecutorService executor,
                   Uploader uploader,
                   long uploadBudgetNanos) {
        this.config   = config;
        this.sampler  = new FastLodSampler(terrain);
        this.terrain  = terrain;
        this.mesher   = new FastLodMesher(textureArray);
        this.store    = store;
        this.executor = executor;
        this.uploader = uploader;
        this.uploadBudgetNanos = uploadBudgetNanos;
        this.maxInFlight = Math.max(MIN_IN_FLIGHT,
                IN_FLIGHT_PER_WORKER * config.getChunkBuildThreads());
    }

    public void updateRing(int playerCx, int playerCz) {
        if (shutdown) return;
        int range = config.getLodRange();
        if (!config.isLodEnabled() || range <= 0) {
            evictAll();
            return;
        }
        int inner = config.getRenderDistance();
        int outer = inner + range;
        FastLodQuality quality = config.getLodQuality();
        long signature = ((long) inner << 40) ^ ((long) range << 16) ^ quality.ordinal();
        if (signature != lastRingSignature) {
            lastRingSignature = signature;
            try {
                int cs = com.stonebreak.world.operations.WorldConfiguration.CHUNK_SIZE;
                terrain.lodRing(inner * cs, (outer + FastLodBandPolicy.HANDOVER_RING) * cs, quality.blocksPerCell());
            } catch (RuntimeException e) {
                // sizing only: a terrain that is closing keeps its caches as they are
            }
        }
        long column = packColumn(playerCx, playerCz);
        if (ringSettled && column == scannedColumn && inner == scannedInner && range == scannedRange
                && quality == scannedQuality && inFlight.isEmpty() && readyToUpload.isEmpty()) {
            return;
        }
        lastPlayerColumn = column;
        int held = 0;

        // Pass 1: evict anything that has fallen outside the ring entirely.
        // Two things are deliberately NOT evicted here, both for the same
        // reason — never leave a column with nothing drawing it:
        //   * band-change transitions (wanted != key.level but wanted != null).
        //     The old node keeps rendering until the replacement uploads; the
        //     handover happens inside applyGLUpdates.
        //   * nodes the render pass is currently using as hole cover, see
        //     isCoveringAHole. They leave on the tick after the detail chunk
        //     actually starts drawing.
        for (Iterator<Map.Entry<FastLodKey, Entry>> it = handles.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<FastLodKey, Entry> e = it.next();
            FastLodKey key = e.getKey();
            FastLodLevel wanted = FastLodBandPolicy.levelFor(
                    chebyshev(key.chunkX(), key.chunkZ(), playerCx, playerCz), inner, range, quality);
            Entry entry = e.getValue();
            if (wanted == null && isCoveringAHole(entry)) {
                held++;
            } else if (wanted == null) {
                it.remove();
                groups.remove(entry);
                long col = packColumn(key.chunkX(), key.chunkZ());
                residentByColumn.remove(col, key);
                enqueueCleanup(entry);
            }
        }

        // Cancel any in-flight job whose target level is no longer desired at
        // its column. Also drop its supersede record so we never evict a live
        // handle for a replacement that's been abandoned.
        inFlight.removeIf(key -> {
            FastLodLevel wanted = FastLodBandPolicy.levelFor(
                    chebyshev(key.chunkX(), key.chunkZ(), playerCx, playerCz), inner, range, quality);
            if (!matches(key, wanted, quality)) {
                pendingSupersede.remove(key);
                return true;
            }
            return false;
        });

        // Purge supersede records whose target is no longer wanted at all —
        // covers records orphaned by a failed/empty generate (the job left
        // inFlight without ever reaching the upload path, so neither the
        // cancellation pass above nor applyGLUpdates would ever clean them).
        pendingSupersede.keySet().removeIf(key -> !matches(key,
                FastLodBandPolicy.levelFor(
                        chebyshev(key.chunkX(), key.chunkZ(), playerCx, playerCz), inner, range, quality),
                quality));
        backoff.keySet().removeIf(key -> !matches(key,
                FastLodBandPolicy.levelFor(
                        chebyshev(key.chunkX(), key.chunkZ(), playerCx, playerCz), inner, range, quality),
                quality));
        long now = clock.getAsLong();

        // Pass 2: enumerate desired nodes in the ring. For each column pick
        // the detail level the band policy wants. If the resident node is
        // already at that level, nothing to do. If it's at a different level
        // schedule the correct one and record a supersede so the old node is
        // retired atomically with the new upload. Empty columns just schedule.
        List<FastLodKey> missing = new ArrayList<>();
        for (int dx = -outer; dx <= outer; dx++) {
            for (int dz = -outer; dz <= outer; dz++) {
                int d = Math.max(Math.abs(dx), Math.abs(dz));
                FastLodLevel wanted = FastLodBandPolicy.levelFor(d, inner, range, quality);
                if (wanted == null) continue;
                int cx = playerCx + dx, cz = playerCz + dz;
                boolean carves = quality.carves(wanted), trees = quality.drawsTrees(wanted);
                // The column already holds exactly the wanted node (the steady state for nearly every column):
                // nothing to do, and no key to build for it - the scan used to allocate one per ring column per
                // tick (a sixth of a session's Java garbage, 2026-11-20). Same outcome as the checks below,
                // which all end in `continue` for a resident target.
                FastLodKey resident = residentByColumn.get(packColumn(cx, cz));
                if (resident != null && resident.level() == wanted && resident.carved() == carves
                        && resident.trees() == (trees || wanted == FastLodLevel.L0)) {
                    continue;
                }
                FastLodKey target = FastLodKey.of(wanted, cx, cz, carves, trees);
                if (handles.containsKey(target) || inFlight.contains(target)) continue;
                Backoff failed = backoff.get(target);
                if (failed != null && now - failed.retryAtNanos() < 0) continue;

                if (target.equals(resident)) continue;
                if (resident != null) {
                    // Band change — remember which handle to retire once the
                    // replacement lands. putIfAbsent so a late tick that sees
                    // the same transition doesn't stomp an earlier record.
                    pendingSupersede.putIfAbsent(target, resident);
                }
                missing.add(target);
            }
        }
        scannedColumn = column;
        scannedInner = inner;
        scannedRange = range;
        scannedQuality = quality;
        // Settled only when nothing is pending either: a job that lands (or fails
        // to upload) after this scan must be followed by one more scan, which the
        // gate allows because this flag stays false. A node waiting out a failure
        // backoff is skipped above, not missing, so it holds the gate open too —
        // otherwise its retry would never be scheduled.
        ringSettled = missing.isEmpty() && held == 0 && inFlight.isEmpty() && readyToUpload.isEmpty()
                && backoff.isEmpty();
        if (missing.isEmpty()) return;

        missing.sort((a, b) -> Integer.compare(
                chebyshev(a.chunkX(), a.chunkZ(), playerCx, playerCz),
                chebyshev(b.chunkX(), b.chunkZ(), playerCx, playerCz)));

        // Bound how much work can be queued behind the executor. updateRing runs every
        // frame and re-sorts `missing` nearest-first, so a shallow queue is re-picked
        // constantly and near work starts almost immediately. Without the bound the ring
        // dumps every wanted node into a FIFO in one burst (4056 of them at the default
        // range) and a band upgrade the player is walking into waits behind thousands of
        // far-ring nodes queued seconds earlier — the LOD stays coarse long after the
        // player is close enough to see it.
        int queueBudget = Math.max(0, maxInFlight - inFlight.size());
        int toSchedule = Math.min(Math.min(missing.size(), MAX_SCHEDULES_PER_TICK), queueBudget);
        for (int i = 0; i < toSchedule; i++) {
            FastLodKey key = missing.get(i);
            if (!inFlight.add(key)) continue;
            executor.submit(() -> runGenerate(key));
        }
    }

    /**
     * True while this node is the only thing drawing its column, so dropping it now
     * would punch a visible hole.
     *
     * <p>The band policy stops wanting a node once the player is more than
     * {@link FastLodBandPolicy#PRELOAD_RING} chunks inside it, on the assumption that the
     * detail chunk underneath has arrived by then. When it hasn't — the player walked or flew
     * inward faster than chunks could mesh — the old unconditional eviction deleted the
     * preload node that was covering the gap, and the column went to void until the mesh
     * landed. Holding the node costs one already-built mesh and resolves on the next tick,
     * because the render pass sets {@code nativeCovered} the first frame the detail chunk
     * actually draws.
     *
     * <p>Reads render-thread state from the logic thread. Both fields are volatile, and a
     * value one frame stale only shifts eviction by a tick either way — {@code nativeCovered}
     * latches on coverage, so this cannot pin a node indefinitely.
     */
    private static boolean isCoveringAHole(Entry entry) {
        return !entry.nativeCovered && entry.fade > 0f;
    }

    public void applyGLUpdates() {
        applyGLUpdates(null);
    }

    /**
     * Drains ready meshes to the GPU and closes retired handles. When
     * {@code regionUploader} is non-null, terrain/water meshes upload into the
     * shared region arenas (multidraw batching); null keeps the legacy
     * per-node handle path (regions disabled, headless tests, teardown drain).
     */
    public void applyGLUpdates(RegionUploader regionUploader) {
        if (!shutdown) {
            // Upload until we hit either the hard count cap or the wall-clock
            // budget. The count cap is a safety belt; the time budget is what
            // usually binds, so a cold reveal drains as fast as the GPU allows
            // without a single frame spiking beyond ~3ms of upload work.
            long deadline = System.nanoTime() + uploadBudgetNanos;
            for (int i = 0; i < MAX_UPLOADS_PER_FRAME; i++) {
                Ready r = readyToUpload.poll();
                if (r == null) break;
                inFlight.remove(r.key);

                // If the in-flight cancellation pass already rejected this key,
                // drop the mesh on the floor and move on.
                if (!isStillWanted(r.key)) {
                    pendingSupersede.remove(r.key);
                } else if (handles.containsKey(r.key)) {
                    // Duplicate upload — shouldn't normally happen but is harmless.
                    pendingSupersede.remove(r.key);
                } else {
                    try {
                        // Region path first (multidraw batching); legacy
                        // per-node handle when unavailable or unqualified.
                        com.openmason.engine.voxel.mms.mmsRegion.MmsRegionMeshHandle rh = null;
                        MmsRenderableHandle h = null;
                        if (regionUploader != null) {
                            rh = regionUploader.upload(false, r.key.chunkX(), r.key.chunkZ(),
                                    r.meshData, r.minY, r.maxY);
                        }
                        if (rh == null) {
                            h = uploader.upload(r.meshData);
                        }
                        com.openmason.engine.voxel.mms.mmsRegion.MmsRegionMeshHandle rwh = null;
                        MmsRenderableHandle wh = null;
                        if (r.waterMeshData != null) {
                            try {
                                if (regionUploader != null) {
                                    rwh = regionUploader.upload(true, r.key.chunkX(), r.key.chunkZ(),
                                            r.waterMeshData, r.minY, r.maxY);
                                }
                                if (rwh == null) {
                                    wh = uploader.upload(r.waterMeshData);
                                }
                            } catch (Exception waterEx) {
                                // Keep the pair atomic: a node must never render
                                // seabed without its sheet.
                                closeQuietly(rh);
                                closeQuietly(h);
                                throw waterEx;
                            }
                        }
                        Entry entry = new Entry(r.key, h, wh, rh, rwh, r.minY, r.maxY);
                        // Band-change replacement: inherit the outgoing node's
                        // crossfade state so the level swap doesn't re-dissolve.
                        FastLodKey oldKey = pendingSupersede.get(r.key);
                        Entry replacing = (oldKey != null) ? handles.get(oldKey) : null;
                        if (replacing != null) {
                            entry.fade = replacing.fade;
                            entry.nativeCovered = replacing.nativeCovered;
                        }
                        Entry displaced = handles.put(r.key, entry);
                        if (displaced != null) groups.remove(displaced);
                        groups.add(entry);
                        residentByColumn.put(packColumn(r.key.chunkX(), r.key.chunkZ()), r.key);
                        retireSupersededFor(r.key);
                    } catch (Exception e) {
                        pendingSupersede.remove(r.key);
                        System.err.println("[FastLodManager] Upload failed for " + r.key + ": " + e.getMessage());
                    }
                }

                if (System.nanoTime() >= deadline) break;
            }
        }

        int cleanupBudget = shutdown ? Integer.MAX_VALUE : MAX_CLEANUPS_PER_FRAME;
        for (int i = 0; i < cleanupBudget; i++) {
            AutoCloseable h = cleanupQueue.poll();
            if (h == null) break;
            try { h.close(); } catch (Exception e) {
                System.err.println("[FastLodManager] Cleanup error: " + e.getMessage());
            }
        }
    }

    private static void closeQuietly(AutoCloseable c) {
        if (c == null) return;
        try { c.close(); } catch (Exception ignored) { }
    }

    /**
     * Retires the old-level handle that this {@code newKey} replaces.
     * Called immediately after the new upload enters {@link #handles} so the
     * swap is visually atomic to the renderer.
     */
    private void retireSupersededFor(FastLodKey newKey) {
        FastLodKey old = pendingSupersede.remove(newKey);
        if (old == null || old.equals(newKey)) return;
        Entry retired = handles.remove(old);
        if (retired != null) {
            groups.remove(retired);
            enqueueCleanup(retired);
        }
        // residentByColumn was already updated to newKey by the caller before
        // this method ran; the conditional remove below is a no-op in the
        // normal case and safely handles any racy retire that beat it.
        residentByColumn.remove(packColumn(old.chunkX(), old.chunkZ()), old);
    }

    private boolean isStillWanted(FastLodKey key) {
        // Band-change supersedes are always honoured so transitions stay
        // seamless — the supersede record is dropped by updateRing the moment
        // its target stops being wanted, so its presence means "still valid".
        if (pendingSupersede.containsKey(key)) return true;
        int range = config.getLodRange();
        if (!config.isLodEnabled() || range <= 0) return false;
        // Re-validate against the ring as of the latest updateRing tick.
        // Rejecting here skips the GPU upload entirely — without this, a mesh
        // finished for a column the player has already left gets uploaded and
        // then immediately evicted next tick (wasted budget + handle churn
        // during fast travel).
        long col = lastPlayerColumn;
        int playerCx = (int) (col >> 32);
        int playerCz = (int) col;
        FastLodQuality quality = config.getLodQuality();
        FastLodLevel wanted = FastLodBandPolicy.levelFor(
                chebyshev(key.chunkX(), key.chunkZ(), playerCx, playerCz),
                config.getRenderDistance(), range, quality);
        return matches(key, wanted, quality);
    }

    /** True when {@code key} is exactly the node the ring wants at its column. */
    private static boolean matches(FastLodKey key, FastLodLevel wanted, FastLodQuality quality) {
        return wanted == key.level() && quality.carves(wanted) == key.carved()
                && (quality.drawsTrees(wanted) || wanted == FastLodLevel.L0) == key.trees();
    }

    public Collection<Entry> visibleHandles() {
        return handles.values();
    }

    /** The nodes of {@link #visibleHandles} by region. */
    public NodeGroups groups() {
        return groups;
    }

    /** Inner radius (chunks) beyond which LOD is allowed to be drawn. */
    public int innerRadius() {
        return config.getRenderDistance();
    }

    /**
     * Attaches the rendered world's octree LOD ({@link OctreeLod}): it lives exactly as long as this manager and
     * closes first in {@link #shutdown()} (world switch / cleanup, before the world it reads closes).
     */
    public void attachOctree(OctreeLod lod) {
        OctreeLod old = this.octree;
        this.octree = lod;
        if (old != null && old != lod) {
            old.close();
        }
        if (shutdown && lod != null) {
            lod.close();
        }
    }

    /** The attached octree LOD, or null. */
    public OctreeLod octree() {
        return octree;
    }

    public void shutdown() {
        if (shutdown) return;
        shutdown = true;
        OctreeLod o = octree;
        if (o != null) {
            o.close();
        }
        executor.shutdown();
        try {
            if (!executor.awaitTermination(
                    WorldConfiguration.CHUNK_BUILD_EXECUTOR_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        readyToUpload.clear();

        List<Entry> drained = new ArrayList<>(handles.size());
        for (Iterator<Map.Entry<FastLodKey, Entry>> it = handles.entrySet().iterator(); it.hasNext(); ) {
            drained.add(it.next().getValue());
            it.remove();
        }
        groups.clear();
        inFlight.clear();
        residentByColumn.clear();
        pendingSupersede.clear();
        backoff.clear();
        for (Entry e : drained) {
            enqueueCleanup(e);
        }

        if (store != null) {
            try { store.close(); } catch (Exception e) {
                System.err.println("[FastLodManager] Store close error: " + e.getMessage());
            }
        }
    }

    private void runGenerate(FastLodKey key) {
        // Cooperative cancellation: updateRing edits inFlight when a job's
        // target level stops being wanted, but the submitted task itself was
        // never cancelled — without these checks it would still burn a full
        // store load + terrain sample + mesh build for a node nobody wants.
        if (shutdown || !inFlight.contains(key)) return;
        try {
            FastLodChunkData data = null;
            if (store != null) {
                data = store.tryLoad(key);
                if (shutdown || !inFlight.contains(key)) return;
            }
            if (data == null) {
                // Tiles a model-backed terrain misses are asked for by distance from the player (FX2): nearest first.
                long col = lastPlayerColumn;
                long distanceBlocks = (long) chebyshev(key.chunkX(), key.chunkZ(), (int) (col >> 32), (int) col)
                        * WorldConfiguration.CHUNK_SIZE;
                data = sampler.sample(key, distanceBlocks);
                if (store != null) {
                    store.saveAsync(data);
                }
            }
            backoff.remove(key);
            FastLodMesher.Result result = mesher.build(data);
            if (result.mesh().isEmpty() && result.waterMesh() == null) {
                inFlight.remove(key);
                pendingSupersede.remove(key);
                return;
            }
            // Pack to the interleaved GPU layout here on the worker: the GL
            // upload becomes a bulk copy and the meshes qualify for the shared
            // region arenas (multidraw batching) instead of per-node VAOs.
            // Local-position formats encode against the 16×16-chunk LOD REGION origin
            // so every node in a FastLodRegionBatcher arena shares one origin.
            MmsVertexFormat fmt = MmsVertexFormat.active();
            float ox = FastLodRegionBatcher.regionOrigin(key.chunkX());
            float oz = FastLodRegionBatcher.regionOrigin(key.chunkZ());
            readyToUpload.offer(new Ready(key, result.mesh().toPacked(fmt, ox, 0f, oz),
                    result.waterMesh() != null ? result.waterMesh().toPacked(fmt, ox, 0f, oz) : null,
                    result.minY(), result.maxY()));
        } catch (Exception e) {
            inFlight.remove(key);
            pendingSupersede.remove(key);
            if (shutdown) {
                return; // the terrain source was closed under a node mid-sample: not a failure
            }
            long now = clock.getAsLong();
            backoff.compute(key, (k, prev) -> {
                int failures = prev == null ? 1 : prev.failures() + 1;
                long wait = Math.min(MAX_RETRY_BACKOFF_NANOS, RETRY_BACKOFF_NANOS << Math.min(failures - 1, 5));
                return new Backoff(now + wait, failures);
            });
            if (com.stonebreak.world.generation.TerrainClosedException.isCause(e)) {
                return; // the terrain is shutting down (generator closing, tile service stopped on quit): expected
            }
            logFailure(key, e, now);
        }
    }

    /** One line per {@link #FAILURE_LOG_INTERVAL_NANOS}: a dead terrain service fails every node in the ring. */
    private void logFailure(FastLodKey key, Exception e, long now) {
        long last = lastFailureLogNanos.get();
        if ((last != 0 && now - last < FAILURE_LOG_INTERVAL_NANOS) || !lastFailureLogNanos.compareAndSet(last, now)) {
            unloggedFailures.incrementAndGet();
            return;
        }
        int more = unloggedFailures.getAndSet(0);
        System.err.println("[FastLodManager] Generate failed for " + key + ": " + e.getMessage()
                + (more > 0 ? " (+" + more + " more failures since the last report)" : "")
                + "; retrying with backoff");
    }

    private void evictAll() {
        ringSettled = false;
        List<Entry> drained = new ArrayList<>(handles.size());
        for (Iterator<Map.Entry<FastLodKey, Entry>> it = handles.entrySet().iterator(); it.hasNext(); ) {
            drained.add(it.next().getValue());
            it.remove();
        }
        groups.clear();
        inFlight.clear();
        readyToUpload.clear();
        residentByColumn.clear();
        pendingSupersede.clear();
        backoff.clear();
        for (Entry e : drained) {
            enqueueCleanup(e);
        }
    }

    /** Queues an entry's GPU handles (either representation) for release. */
    private void enqueueCleanup(Entry entry) {
        if (entry.handle != null) {
            cleanupQueue.offer(entry.handle);
        }
        if (entry.waterHandle != null) {
            cleanupQueue.offer(entry.waterHandle);
        }
        if (entry.regionHandle != null) {
            cleanupQueue.offer(entry.regionHandle);
        }
        if (entry.regionWaterHandle != null) {
            cleanupQueue.offer(entry.regionWaterHandle);
        }
    }

    private static int chebyshev(int x, int z, int cx, int cz) {
        return Math.max(Math.abs(x - cx), Math.abs(z - cz));
    }

    /** Packs a chunk coordinate pair into a long for hash-map indexing. */
    private static long packColumn(int cx, int cz) {
        return (((long) cx) << 32) | (cz & 0xFFFFFFFFL);
    }

    public static final class Entry {
        public final FastLodKey key;
        /** Legacy per-node terrain handle; null when the mesh lives in a region arena. */
        public final MmsRenderableHandle handle;
        /**
         * Water-sheet mesh handle, or {@code null} for nodes without submerged
         * cells (or whose sheet lives in a region arena). Drawn by the
         * dedicated water pass (same shader as native water) at this entry's
         * crossfade opacity.
         */
        public final MmsRenderableHandle waterHandle;
        /** Region-arena terrain handle (multidraw batching); null on the legacy path. */
        public final com.openmason.engine.voxel.mms.mmsRegion.MmsRegionMeshHandle regionHandle;
        /** Region-arena water-sheet handle; null when no water or on the legacy path. */
        public final com.openmason.engine.voxel.mms.mmsRegion.MmsRegionMeshHandle regionWaterHandle;
        /** Exact vertex Y bounds of the node's meshes — feed per-node frustum AABBs. */
        public final float minY, maxY;
        /**
         * Crossfade opacity in [0,1], owned by the render pass (GL thread only).
         * New nodes dissolve in from 0; band-change replacements inherit the
         * superseded node's value so level swaps stay visually atomic.
         */
        public volatile float fade;
        /**
         * Render-pass bookkeeping: true while a resident native chunk mesh
         * covers this column, so leaving the native disk snaps the node solid
         * instead of fading in over a hole.
         */
        public volatile boolean nativeCovered;
        /** Render pass (GL thread): cached octree FALLBACK coverage of this column, valid for {@link #coverStamp}. */
        public boolean fallbackCovered;
        public long coverStamp = -1;
        /**
         * Octree handover (render pass, GL thread): seconds this node keeps drawing after its footprint stopped
         * being a FALLBACK footprint, so whatever replaced it (octree nodes fading in, READY detail) is drawn
         * before it goes - never a frame of hole.
         */
        public float hold;
        public Entry(FastLodKey key, MmsRenderableHandle handle, float minY, float maxY) {
            this(key, handle, null, null, null, minY, maxY);
        }

        public Entry(FastLodKey key, MmsRenderableHandle handle, MmsRenderableHandle waterHandle,
                     float minY, float maxY) {
            this(key, handle, waterHandle, null, null, minY, maxY);
        }

        public Entry(FastLodKey key, MmsRenderableHandle handle, MmsRenderableHandle waterHandle,
                     com.openmason.engine.voxel.mms.mmsRegion.MmsRegionMeshHandle regionHandle,
                     com.openmason.engine.voxel.mms.mmsRegion.MmsRegionMeshHandle regionWaterHandle,
                     float minY, float maxY) {
            this.key = key;
            this.handle = handle;
            this.waterHandle = waterHandle;
            this.regionHandle = regionHandle;
            this.regionWaterHandle = regionWaterHandle;
            this.minY = minY;
            this.maxY = maxY;
        }
    }

    private static final class Ready {
        final FastLodKey key;
        final MmsMeshData meshData;
        final MmsMeshData waterMeshData;   // null when the node has no water
        final float minY, maxY;
        Ready(FastLodKey key, MmsMeshData meshData, MmsMeshData waterMeshData,
              float minY, float maxY) {
            this.key = key;
            this.meshData = meshData;
            this.waterMeshData = waterMeshData;
            this.minY = minY;
            this.maxY = maxY;
        }
    }
}
