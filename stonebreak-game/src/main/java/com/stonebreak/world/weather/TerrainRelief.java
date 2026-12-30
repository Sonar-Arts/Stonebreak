package com.stonebreak.world.weather;

import com.stonebreak.world.generation.TerrainClosedException;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The ground as the clouds meet it: coarse surface heights around the camera, in world-space {@link #CELL}-block cells,
 * fetched on a worker thread in {@link #TILE_CELLS}-cell tiles, nearest first. It cuts off the cloud that is inside a
 * mountain. Rain and lightning sample it here and the renderer uploads the same tiles, so both see one ground. Where no
 * tile is ready it is 0, which leaves the clouds as they are.
 */
public final class TerrainRelief implements AutoCloseable {

    /** Fills {@code out[ix*count + iz]} with surface heights; see {@code TerrainGenerator.sampleReliefHeights}. */
    @FunctionalInterface
    public interface HeightSource {
        void sample(int worldX0, int worldZ0, int count, int stride, int[] out);
    }

    /** The cloud map's own cell, so the two maps wrap at the same distance. */
    public static final int CELL = Math.round(NativeWeather.LAYOUT.cell());
    public static final int TILE_CELLS = 64;
    public static final int TILE_BLOCKS = TILE_CELLS * CELL;
    /** Tiles kept on each side of the focus tile. */
    public static final int RADIUS_TILES = 7;
    /** Tiles per wrap of the GPU copy; must hold the whole window. */
    public static final int PERIOD_TILES = 16;

    private final HeightSource heights;
    /** Heights per tile, z-major (the layout a texture upload takes). */
    private final Map<Long, float[]> tiles = new ConcurrentHashMap<>();
    private final Object lock = new Object();
    private final Thread worker;
    private int focusX, focusZ;     // guarded by lock
    private boolean focused;
    private volatile boolean closed;
    private boolean warned;

    public TerrainRelief(HeightSource heights) {
        this.heights = heights;
        this.worker = new Thread(this::run, "TerrainRelief");
        worker.setDaemon(true);
        worker.setPriority(Thread.MIN_PRIORITY);
        worker.start();
    }

    /** Centres the relief on world column ({@code worldX}, {@code worldZ}). Cheap; call every frame. */
    public void focus(double worldX, double worldZ) {
        int tx = Math.floorDiv((int) Math.floor(worldX), TILE_BLOCKS);
        int tz = Math.floorDiv((int) Math.floor(worldZ), TILE_BLOCKS);
        synchronized (lock) {
            if (focused && tx == focusX && tz == focusZ) return;
            focusX = tx;
            focusZ = tz;
            focused = true;
            lock.notifyAll();
        }
    }

    /** The heights of tile ({@code tx}, {@code tz}), z-major, or null while it isn't ready. */
    public float[] tile(int tx, int tz) {
        return tiles.get(key(tx, tz));
    }

    /** The height at a world position, bilinear between cell centres as the GPU's filtered lookup is. */
    public float height(double worldX, double worldZ) {
        double u = worldX / CELL - 0.5, v = worldZ / CELL - 0.5;
        int i = (int) Math.floor(u), j = (int) Math.floor(v);
        float fu = (float) (u - i), fv = (float) (v - j);
        float near = cell(i, j) + (cell(i + 1, j) - cell(i, j)) * fu;
        float far = cell(i, j + 1) + (cell(i + 1, j + 1) - cell(i, j + 1)) * fu;
        return near + (far - near) * fv;
    }

    private float cell(int i, int j) {
        float[] t = tiles.get(key(Math.floorDiv(i, TILE_CELLS), Math.floorDiv(j, TILE_CELLS)));
        return t == null ? 0f : t[Math.floorMod(j, TILE_CELLS) * TILE_CELLS + Math.floorMod(i, TILE_CELLS)];
    }

    @Override
    public void close() {
        closed = true;
        worker.interrupt();
    }

    private void run() {
        try {
            while (!closed) {
                int x, z;
                synchronized (lock) {
                    while (!focused) lock.wait();
                    x = focusX;
                    z = focusZ;
                }
                if (fetchNearest(x, z)) continue;
                synchronized (lock) {
                    if (x == focusX && z == focusZ) lock.wait();
                }
            }
        } catch (InterruptedException e) {
            // closed
        }
    }

    /** Fetches the nearest missing tile of the window around ({@code x}, {@code z}); false when it is complete. */
    private boolean fetchNearest(int x, int z) {
        tiles.keySet().removeIf(k -> ring((int) (k >> 32) - x, (int) (long) k - z) > RADIUS_TILES);
        for (int d = 0; d <= RADIUS_TILES; d++) {
            for (int dx = -d; dx <= d; dx++) {
                for (int dz = -d; dz <= d; dz++) {
                    if (ring(dx, dz) != d || tiles.containsKey(key(x + dx, z + dz))) continue;
                    tiles.put(key(x + dx, z + dz), fetch(x + dx, z + dz));
                    return true;
                }
            }
        }
        return false;
    }

    private float[] fetch(int tx, int tz) {
        int[] h = new int[TILE_CELLS * TILE_CELLS];
        try {
            // Probes at cell centres.
            heights.sample(tx * TILE_BLOCKS + CELL / 2, tz * TILE_BLOCKS + CELL / 2, TILE_CELLS, CELL, h);
        } catch (RuntimeException e) {
            // No terrain service (or it failed): this tile stays flat rather than retried forever.
            // A terrain shutting down (quit, world switch) refuses quietly: expected, not a relief failure.
            if (!warned && !closed && !TerrainClosedException.isCause(e)) {
                warned = true;
                System.err.println("[TerrainRelief] relief unavailable, clouds ignore terrain there: " + e);
            }
            Arrays.fill(h, 0);
        }
        float[] out = new float[h.length];
        for (int ix = 0; ix < TILE_CELLS; ix++) {
            for (int iz = 0; iz < TILE_CELLS; iz++) out[iz * TILE_CELLS + ix] = h[ix * TILE_CELLS + iz];
        }
        return out;
    }

    private static long key(int tx, int tz) {
        return ((long) tx << 32) | (tz & 0xFFFFFFFFL);
    }

    private static int ring(int dx, int dz) {
        return Math.max(Math.abs(dx), Math.abs(dz));
    }
}
