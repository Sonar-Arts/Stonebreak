package com.stonebreak.rendering.gameWorld.regions;

import com.openmason.engine.voxel.world.CubePos;
import com.openmason.engine.voxel.world.CubeStream;
import com.openmason.engine.voxel.world.StreamMesh;
import com.stonebreak.world.World;
import com.stonebreak.world.chunk.Cube;
import com.stonebreak.world.voxel.CubeEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Binds the rendered {@link World} to the cube region renderer: the world's stream events
 * ({@link CubeEvents}) feed {@link ChunkRegionRenderer} - REMESHED meshes upload (or drop when empty),
 * UNLOADED cubes free their meshes, COLUMN_READY / UNREADY drive the FastLOD handover (enable bits here,
 * node fades in the LOD pass through {@link #addColumnListener}).
 *
 * <p>Attach once per rendered world ({@link #attach}, idempotent - the world renderer calls it every frame).
 * Attaching a new world detaches the previous one, frees every mesh and asks the new world's stream to re-mesh
 * every installed cube ({@code CubeStream.remeshAll}), so meshes handed out before the attach (and dropped for
 * want of a consumer) come back. Events are consumed only on the thread that
 * attached (the GL thread): a world ticked elsewhere would upload from a thread without a context, so its
 * meshes are refused (logged once).
 *
 * <p><b>Upload failures</b> (2026-12-03): a mesh the region renderer could not upload (arena full, GL error)
 * leaves the cube without geometry while the stream believes the host holds it - nothing would ever re-send it.
 * Such a cube is asked for again ({@code CubeStream.remeshCube}) after a backoff that doubles per failure
 * ({@link #RETRY_FIRST_NS} .. {@link #RETRY_MAX_NS}); the check runs from {@link #attach} and costs nothing
 * while no upload failed.
 */
public final class CubeTerrain implements CubeEvents.MeshConsumer, CubeEvents.UnloadListener,
        CubeEvents.ColumnReadinessListener, CubeEvents.InstallListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(CubeTerrain.class);
    private static final CubeTerrain INSTANCE = new CubeTerrain();
    static final long RETRY_FIRST_NS = 500_000_000L;
    static final long RETRY_MAX_NS = 30_000_000_000L;

    /** A cube whose mesh failed to upload: when to ask for it again, and the backoff after that. */
    private static final class Retry {
        long dueNs;
        long backoffNs = RETRY_FIRST_NS;
    }

    private final List<CubeEvents.ColumnReadinessListener> columnListeners = new CopyOnWriteArrayList<>();
    private World world;
    private Thread glThread;
    private boolean warnedThread;
    private final Map<CubePos, Retry> failedUploads = new HashMap<>();

    CubeTerrain() {
    }

    /** Makes {@code world} the rendered world (GL thread). Null detaches. Idempotent. */
    public static void attach(World world) {
        INSTANCE.bind(world);
        INSTANCE.retryFailedUploads(System.nanoTime());
    }

    /** Cubes waiting to have a failed mesh upload retried (debug overlay / tests). */
    public static int pendingUploadRetries() {
        return INSTANCE.failedUploads.size();
    }

    /** The world the renderer currently consumes, or null. */
    public static World attached() {
        return INSTANCE.world;
    }

    /** FastLOD hook: column readiness of the attached world, after the renderer's own enable update. */
    public static void addColumnListener(CubeEvents.ColumnReadinessListener listener) {
        INSTANCE.columnListeners.add(listener);
    }

    public static void removeColumnListener(CubeEvents.ColumnReadinessListener listener) {
        INSTANCE.columnListeners.remove(listener);
    }

    private void bind(World next) {
        if (next == world) {
            return;
        }
        if (world != null) {
            world.removeMeshConsumer(this);
            world.removeUnloadListener(this);
            world.removeColumnReadinessListener(this);
            world.removeInstallListener(this);
        }
        if (ChunkRegionRenderer.isEnabled()) {
            ChunkRegionRenderer.getInstance().reset();
        }
        world = next;
        failedUploads.clear();   // remeshAll below re-delivers everything
        glThread = Thread.currentThread();
        warnedThread = false;
        if (next != null) {
            next.addMeshConsumer(this);
            next.addUnloadListener(this);
            next.addColumnReadinessListener(this);
            next.addInstallListener(this);
            remeshAll(next);
        }
    }

    /** Re-delivers every installed cube's mesh (owner thread = this GL thread). */
    private static void remeshAll(World w) {
        var stream = w.stream();
        if (stream == null || w.isClosed()) {
            return;
        }
        try {
            stream.remeshAll();
        } catch (RuntimeException e) {
            LOGGER.warn("remeshAll on attach failed: {}", e.getMessage());
        }
    }

    private boolean onGlThread(World w) {
        if (w != world) {
            return false; // a stale registration of a detached world
        }
        if (Thread.currentThread() == glThread) {
            return true;
        }
        if (!warnedThread) {
            warnedThread = true;
            LOGGER.warn("Cube events of the rendered world arrive on {} (not the GL thread {}): terrain meshes "
                + "are refused", Thread.currentThread().getName(), glThread.getName());
        }
        return false;
    }

    @Override
    public void onCubeMesh(World w, StreamMesh mesh) {
        if (!onGlThread(w) || !ChunkRegionRenderer.isEnabled()) {
            return;
        }
        long cx = mesh.cx(), cy = mesh.cy(), cz = mesh.cz();
        ChunkRegionRenderer renderer = ChunkRegionRenderer.getInstance();
        long failuresBefore = renderer.uploadFailures();
        CubeDraw draw = renderer.accept(mesh, w.isColumnReady(cx, cz));
        noteUpload(new CubePos(cx, cy, cz), renderer.uploadFailures() != failuresBefore, System.nanoTime());
        Cube cube = w.getCube(cx, cy, cz);
        if (cube != null) {
            cube.setRenderState(draw);
        }
    }

    @Override
    public void onCubeInstalled(World w, Cube cube) {
        if (!onGlThread(w) || !ChunkRegionRenderer.isEnabled()) {
            return;
        }
        cube.setRenderState(ChunkRegionRenderer.getInstance().get(cube.cx(), cube.cy(), cube.cz()));
    }

    @Override
    public void onCubeUnloaded(World w, Cube cube) {
        if (!onGlThread(w) || !ChunkRegionRenderer.isEnabled()) {
            return;
        }
        ChunkRegionRenderer.getInstance().drop(cube.cx(), cube.cy(), cube.cz());
        cube.setRenderState(null);
        failedUploads.remove(cube.pos());
    }

    /** Records the outcome of one mesh upload: a failure (re)arms the cube's retry, a success clears it. */
    void noteUpload(CubePos pos, boolean failed, long nowNs) {
        if (!failed) {
            if (!failedUploads.isEmpty()) {
                failedUploads.remove(pos);
            }
            return;
        }
        Retry r = failedUploads.get(pos);
        if (r == null) {
            r = new Retry();
            failedUploads.put(pos, r);
        } else {
            r.backoffNs = Math.min(RETRY_MAX_NS, r.backoffNs * 2);
        }
        r.dueNs = nowNs + r.backoffNs;
    }

    /** Asks the stream again for every cube whose failed upload is due (GL thread, every frame). */
    void retryFailedUploads(long nowNs) {
        if (failedUploads.isEmpty()) {
            return;
        }
        World w = world;
        CubeStream stream = w == null || w.isClosed() ? null : w.stream();
        retryDue(stream, nowNs);
    }

    /** {@link #retryFailedUploads} against an explicit stream (null: forget every retry). */
    void retryDue(CubeStream stream, long nowNs) {
        if (stream == null) {
            failedUploads.clear();
            return;
        }
        for (Iterator<Map.Entry<CubePos, Retry>> it = failedUploads.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<CubePos, Retry> e = it.next();
            Retry r = e.getValue();
            if (nowNs - r.dueNs < 0) {
                continue;
            }
            CubePos p = e.getKey();
            boolean queued;
            try {
                queued = stream.remeshCube(p.x(), p.y(), p.z());
            } catch (RuntimeException ex) {
                LOGGER.warn("remeshCube ({}, {}, {}) failed: {}", p.x(), p.y(), p.z(), ex.getMessage());
                queued = false;
            }
            if (!queued) {
                it.remove();   // gone from the stream (or an old library): nothing left to retry
                continue;
            }
            // The next upload of the cube decides: a failure re-arms with a longer backoff, a success clears it.
            r.dueNs = nowNs + RETRY_MAX_NS;
        }
    }

    /** Cubes with a failed upload awaiting a retry (tests). */
    int failedUploadCount() {
        return failedUploads.size();
    }

    @Override
    public void onColumnReady(World w, long cx, long cz) {
        if (!onGlThread(w)) {
            return;
        }
        if (ChunkRegionRenderer.isEnabled()) {
            ChunkRegionRenderer.getInstance().setColumnReady(cx, cz, true);
        }
        for (CubeEvents.ColumnReadinessListener l : columnListeners) {
            l.onColumnReady(w, cx, cz);
        }
    }

    @Override
    public void onColumnUnready(World w, long cx, long cz) {
        if (!onGlThread(w)) {
            return;
        }
        if (ChunkRegionRenderer.isEnabled()) {
            ChunkRegionRenderer.getInstance().setColumnReady(cx, cz, false);
        }
        for (CubeEvents.ColumnReadinessListener l : columnListeners) {
            l.onColumnUnready(w, cx, cz);
        }
    }
}
