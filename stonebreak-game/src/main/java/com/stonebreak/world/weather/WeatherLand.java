package com.stonebreak.world.weather;

import com.stonebreak.world.generation.TerrainClosedException;
import com.stonebreak.world.generation.TerrainGenerator;
import com.stonebreak.world.generation.biomes.BiomeType;

import java.util.HashSet;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Tells a {@link NativeWeather} what land its weather lies over: the biomes, a {@link NativeWeather.Layout#landCell}
 * at a time, read from the terrain on a worker thread. The server and every client read the same cells of the same
 * terrain, so they agree; until a cell is read it counts as meadow. All but the reading happens on the weather's thread.
 */
public final class WeatherLand implements AutoCloseable {

    private static final int CELL = NativeWeather.LAYOUT.landCell();
    /** Probes a side of a cell. */
    private static final int PROBES = 2;

    /** {@code climate}: null where it could not be read. */
    private record Cell(int x, int z, LandClimate climate) {
    }

    private final TerrainGenerator terrain;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("WeatherLand").daemon().priority(Thread.MIN_PRIORITY).factory());
    private final Set<Long> asked = new HashSet<>();
    private final Queue<Cell> read = new ConcurrentLinkedQueue<>();
    private int focusX, focusZ;
    private boolean focused;
    /** Cells asked for that have not been handed on; below 0 once all were for the first time. */
    private int missing;
    private volatile boolean closed;

    public WeatherLand(TerrainGenerator terrain) {
        this.terrain = terrain;
    }

    /**
     * Asks for the land within {@code radius} cells of a world position, nearest first, and hands on what has come in.
     *
     * @return true once: when the first of it is there whole
     */
    public boolean update(NativeWeather weather, double worldX, double worldZ, int radius) {
        int x = (int) Math.floor(worldX / CELL), z = (int) Math.floor(worldZ / CELL);
        if (!focused || x != focusX || z != focusZ) {
            focused = true;
            focusX = x;
            focusZ = z;
            for (int d = 0; d <= radius; d++) {
                for (int i = -d; i <= d; i++) {
                    for (int j = -d; j <= d; j++) {
                        if (Math.max(Math.abs(i), Math.abs(j)) == d) ask(x + i, z + j);
                    }
                }
            }
        }
        for (Cell cell; (cell = read.poll()) != null; ) {
            if (cell.climate != null) weather.setLand(cell.x, cell.z, cell.climate);
            if (missing > 0 && --missing == 0) {
                missing = -1;
                return true;
            }
        }
        return false;
    }

    private void ask(int x, int z) {
        if (!asked.add((long) x << 32 | z & 0xFFFFFFFFL)) return;
        if (missing >= 0) missing++;
        worker.execute(() -> {
            if (closed) return;
            BiomeType[] biomes = new BiomeType[PROBES * PROBES];
            int step = CELL / PROBES;
            try {
                terrain.sampleReliefBiomes(x * CELL + step / 2, z * CELL + step / 2, PROBES, step, biomes);
            } catch (RuntimeException e) {
                if (!closed && !TerrainClosedException.isCause(e)) {
                    System.err.println("[WeatherLand] no biomes at cell " + x + ", " + z + ", counted as meadow: " + e);
                }
                read.add(new Cell(x, z, null));
                return;
            }
            read.add(new Cell(x, z, LandClimate.mean(biomes)));
        });
    }

    @Override
    public void close() {
        closed = true;
        worker.shutdownNow();
    }
}
