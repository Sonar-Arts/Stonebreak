package com.stonebreak.world.weather;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.WeatherAbi;
import com.stonebreak.abi.WeatherAbi.sbg_relief_sample;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * The terrain as the weather sees it: coarse relief around the camera, in
 * world-space {@link #CELL}-block cells (terrain doesn't drift with the wind,
 * so unlike the cloud map this is anchored to the world). Rain and lightning read it, and the renderer uploads the same
 * tiles for the clouds, so both see one relief. The server keeps one too, around
 * every place it asks about rain.
 *
 * <p>Tiles are worked out by libstonebreak ({@code sbg_relief}), nearest first, on a thread of this class: the heights they need still come from
 * Java's terrain. Where no tile is ready the relief is flat at height 0, which leaves the
 * clouds as they are. It may be asked from any thread.</p>
 */
public final class TerrainRelief implements AutoCloseable {

    /** Fills {@code out[ix*count + iz]} with surface heights; see {@code TerrainGenerator.sampleReliefHeights}. */
    @FunctionalInterface
    public interface HeightSource {
        void sample(int worldX0, int worldZ0, int count, int stride, int[] out);
    }

    public static final int CELL = CloudField.CELL;
    public static final int TILE_CELLS = WeatherAbi.SBG_RELIEF_TILE;
    public static final int TILE_BLOCKS = TILE_CELLS * CELL;
    /** Tiles kept on each side of the camera's. */
    public static final int RADIUS_TILES = WeatherAbi.SBG_RELIEF_RADIUS;
    /** Tiles per wrap of the GPU copy; must hold the whole window. */
    public static final int PERIOD_TILES = 16;

    /** One relief sample; see {@code sbg_relief_sample} and the channels of a tile. */
    record Sample(float height, float smooth, float gradX, float gradZ, float pileup,
                  float shiftX, float shiftZ, float steer) {
        static final Sample FLAT = new Sample(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f);

        /** A {@code sbg_relief_sample}. */
        MemorySegment in(Scratch s) {
            return s.floats(height, smooth, gradX, gradZ, pileup, shiftX, shiftZ, steer);
        }
    }

    private final HeightSource heights;
    /** {@code sbg_relief*}; it goes with this object, which the worker holds until {@link #close}. */
    private final MemorySegment relief;
    private final Thread worker;
    private volatile boolean closed;

    public TerrainRelief(HeightSource heights) {
        this(heights, RADIUS_TILES);
    }

    /** As {@link #TerrainRelief(HeightSource)}, keeping {@code radius} tiles on each side of each place it is for. */
    public TerrainRelief(HeightSource heights, int radius) {
        this.heights = heights;
        MemorySegment made = WeatherAbi.sbg_relief_create(radius);
        if (made.equals(MemorySegment.NULL)) throw new IllegalStateException(GameLibrary.error());
        relief = made.reinterpret(Arena.ofAuto(), WeatherAbi::sbg_relief_destroy);
        worker = new Thread(this::run, "TerrainRelief");
        worker.setDaemon(true);
        worker.setPriority(Thread.MIN_PRIORITY);
        worker.start();
    }

    /** The {@code sbg_relief*}. */
    MemorySegment handle() {
        return relief;
    }

    /** Centres the relief on world column ({@code worldX}, {@code worldZ}). Cheap; call every frame. */
    public void focus(double worldX, double worldZ) {
        focus(new double[]{worldX, worldZ});
    }

    /** Keeps the relief around each of {@code places} (x, z of each) and drops the rest. Cheap when they stay in their tiles. */
    public void focus(double[] places) {
        try (Scratch s = Scratch.open()) {
            MemorySegment all = s.bytes(8L * places.length);
            MemorySegment.copy(places, 0, all, ValueLayout.JAVA_DOUBLE, 0, places.length);
            GameLibrary.check(WeatherAbi.sbg_relief_focus(relief, all, places.length / 2));
        }
    }

    /** Whether tile ({@code tx}, {@code tz}) is worked out. */
    public boolean has(int tx, int tz) {
        return writeTile(tx, tz, MemorySegment.NULL, MemorySegment.NULL);
    }

    /**
     * Writes tile ({@code tx}, {@code tz}) as the GPU's two maps hold it, x fastest: the height, a float a cell; and pile-up, steering shift x and z
     * and steer, four floats a cell.
     *
     * @return false, and nothing is written, when there is no such tile
     */
    public boolean writeTile(int tx, int tz, MemorySegment height, MemorySegment flow) {
        return GameLibrary.check(WeatherAbi.sbg_relief_tile(relief, tx, tz, height, flow)) != 0;
    }

    /**
     * The relief at a world position, bilinear between cell centres exactly as
     * the GPU's filtered lookup of the uploaded tiles is; cells of tiles not yet
     * ready count as flat.
     */
    Sample sample(double worldX, double worldZ) {
        try (Scratch s = Scratch.open()) {
            MemorySegment r = s.bytes(sbg_relief_sample.BYTES);
            GameLibrary.check(WeatherAbi.sbg_relief_at(relief, worldX, worldZ, r));
            return new Sample(sbg_relief_sample.get_height(r), sbg_relief_sample.get_smooth(r), sbg_relief_sample.get_grad_x(r),
                    sbg_relief_sample.get_grad_z(r), sbg_relief_sample.get_pileup(r), sbg_relief_sample.get_shift_x(r),
                    sbg_relief_sample.get_shift_z(r), sbg_relief_sample.get_steer(r));
        }
    }

    @Override
    public void close() {
        closed = true;
        GameLibrary.check(WeatherAbi.sbg_relief_close(relief));
        worker.interrupt(); // out of a terrain it may be waiting for
    }

    private void run() {
        int[] h = new int[TILE_CELLS * TILE_CELLS];
        boolean warned = false;
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment tile = arena.allocate(ValueLayout.JAVA_INT, 2), all = arena.allocate(ValueLayout.JAVA_INT, h.length);
            while (GameLibrary.check(WeatherAbi.sbg_relief_next(relief, tile)) != 0) {
                int tx = tile.getAtIndex(ValueLayout.JAVA_INT, 0), tz = tile.getAtIndex(ValueLayout.JAVA_INT, 1);
                MemorySegment known = all;
                try {
                    // Probes at cell centres.
                    heights.sample(tx * TILE_BLOCKS + CELL / 2, tz * TILE_BLOCKS + CELL / 2, TILE_CELLS, CELL, h);
                    MemorySegment.copy(h, 0, all, ValueLayout.JAVA_INT, 0, h.length);
                } catch (RuntimeException e) {
                    // No terrain service (or it failed): this tile stays flat rather than retried forever.
                    // A terrain shutting down (quit, world switch) refuses quietly: expected, not a relief failure.
                    if (!warned && !closed && !com.stonebreak.world.generation.TerrainClosedException.isCause(e)) {
                        warned = true;
                        System.err.println("[TerrainRelief] relief unavailable, clouds ignore terrain there: " + e);
                    }
                    known = MemorySegment.NULL;
                }
                GameLibrary.check(WeatherAbi.sbg_relief_heights(relief, tile, known));
            }
        }
    }
}
