package com.stonebreak.rendering.gameWorld.fog;

import com.stonebreak.world.generation.TerrainClosedException;
import com.stonebreak.world.generation.TerrainGenerator;
import com.stonebreak.world.generation.biomes.BiomeType;

import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Where the Shade lies around the camera, for its night fog ({@link ShadeFog}): a window of {@link #CELLS}² cells of
 * {@link #CELL} blocks, holding each cell's Shade coverage (blurred over {@link #BLUR_CELLS} so the fog's edge is soft)
 * and its ground height. It follows the camera in steps of {@link #STEP} cells; each step asks the terrain, on a worker
 * thread, only for the strip that is new. What a cell holds depends on its place alone, never on the window it was
 * worked out in, so the engine's fog map can keep the cells it has.
 */
public final class ShadeFogMap implements AutoCloseable {

    /** The terrain as the fog sees it. */
    public interface Source {
        boolean isShade(int worldX, int worldZ);

        int groundHeight(int worldX, int worldZ);

        static Source of(TerrainGenerator terrain) {
            return new Source() {
                @Override public boolean isShade(int x, int z) { return terrain.getBiomeAt(x, z) == BiomeType.SHADE; }
                @Override public int groundHeight(int x, int z) { return terrain.getShapedHeightAt(x, z); }
            };
        }
    }

    public static final int CELLS = 128;
    public static final int CELL = 8;
    /** Cells the camera may stray from the window's centre before the window follows. */
    static final int STEP = 2;
    static final int BLUR_CELLS = 2;
    /** Shade is known this far past the window: for the blur, and for the neighbours of its outermost cells. */
    private static final int MARGIN = BLUR_CELLS + 1;
    private static final int KNOWN = CELLS + 2 * MARGIN;

    /**
     * One window, immutable. Cell {@code (x, z)} spans the world from {@code (x, z) * CELL} on.
     *
     * @param x        its lowest cell
     * @param z        its lowest cell
     * @param shade    whether the Shade holds each cell's centre, {@link #MARGIN} cells past the window on every side
     * @param coverage row-major in z
     * @param ground   the same; NaN where no fog can lie (neither the cell nor a neighbour has coverage)
     */
    public record Grid(int x, int z, boolean[] shade, float[] coverage, float[] ground) {

        private static int at(int cellX, int cellZ) {
            return cellZ * CELLS + cellX;
        }

        /** Coverage of world cell ({@code cellX}, {@code cellZ}), which must lie in the window. */
        public float coverageOf(long cellX, long cellZ) {
            return coverage[at((int) (cellX - x), (int) (cellZ - z))];
        }

        /** Its ground, 0 where no fog can lie. */
        public float groundOf(long cellX, long cellZ) {
            float h = ground[at((int) (cellX - x), (int) (cellZ - z))];
            return Float.isNaN(h) ? 0f : h;
        }
    }

    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "shade-fog-map");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean building = new AtomicBoolean();
    private volatile Grid grid;
    private volatile Object focusedSource;

    /**
     * Keeps the window around the camera for {@code terrain} (null = none known: no window); call once per frame. Returns at once: a window that has
     * to follow is worked out on the worker and shows up in {@link #grid()} when done.
     */
    public void focus(double cameraX, double cameraZ, TerrainGenerator terrain) {
        if (terrain != focusedSource) {
            focusedSource = terrain;
            grid = null;
        }
        if (terrain == null) return;
        int x = (int) Math.floor(cameraX / CELL) - CELLS / 2;
        int z = (int) Math.floor(cameraZ / CELL) - CELLS / 2;
        Grid from = grid;
        if (from != null && Math.abs(x - from.x()) < STEP && Math.abs(z - from.z()) < STEP) return;
        if (!building.compareAndSet(false, true)) return;
        Source source = Source.of(terrain);
        worker.execute(() -> {
            try {
                Grid built = build(x, z, source, from);
                // A world switched mid-build: drop the stale window, the next focus starts over.
                if (focusedSource == terrain) grid = built;
            } catch (TerrainClosedException e) {
                // The world is closing (its generator shut down mid-build): no window, the next world starts over.
            } finally {
                building.set(false);
            }
        });
    }

    /** The latest window, or null before the first of this world is built. */
    public Grid grid() {
        return grid;
    }

    /** The window whose lowest cell is ({@code x}, {@code z}); what {@code from} (may be null) knows is not asked again. */
    static Grid build(int x, int z, Source source, Grid from) {
        boolean[] shade = new boolean[KNOWN * KNOWN];
        for (int iz = 0; iz < KNOWN; iz++) {
            for (int ix = 0; ix < KNOWN; ix++) {
                int fx = from == null ? -1 : ix + x - from.x(), fz = from == null ? -1 : iz + z - from.z();
                shade[iz * KNOWN + ix] = inside(fx, fz, KNOWN) ? from.shade()[fz * KNOWN + fx]
                        : source.isShade(centre(x - MARGIN + ix), centre(z - MARGIN + iz));
            }
        }
        // Blurred for one cell more than the window on every side: whether a neighbour has coverage.
        int wide = CELLS + 2;
        float[] blurred = blur(shade, wide);
        float[] coverage = new float[CELLS * CELLS];
        float[] ground = new float[CELLS * CELLS];
        Arrays.fill(ground, Float.NaN);
        for (int iz = 0; iz < CELLS; iz++) {
            for (int ix = 0; ix < CELLS; ix++) {
                int i = iz * CELLS + ix;
                coverage[i] = blurred[(iz + 1) * wide + ix + 1];
                if (!anyAround(blurred, wide, ix + 1, iz + 1)) continue;
                int fx = from == null ? -1 : ix + x - from.x(), fz = from == null ? -1 : iz + z - from.z();
                float known = inside(fx, fz, CELLS) ? from.ground()[fz * CELLS + fx] : Float.NaN;
                ground[i] = Float.isNaN(known) ? source.groundHeight(centre(x + ix), centre(z + iz)) : known;
            }
        }
        return new Grid(x, z, shade, coverage, ground);
    }

    private static int centre(int cell) {
        return cell * CELL + CELL / 2;
    }

    private static boolean inside(int x, int z, int side) {
        return x >= 0 && z >= 0 && x < side && z < side;
    }

    private static boolean anyAround(float[] coverage, int side, int x, int z) {
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (coverage[(z + dz) * side + x + dx] > 0f) return true;
            }
        }
        return false;
    }

    /** The share of Shade within BLUR_CELLS each way, for {@code side}² cells; {@code shade} reaches that much further. */
    private static float[] blur(boolean[] shade, int side) {
        int span = 2 * BLUR_CELLS + 1;
        int[] rows = new int[KNOWN * side];
        for (int iz = 0; iz < KNOWN; iz++) {
            for (int ix = 0; ix < side; ix++) {
                int sum = 0;
                for (int d = 0; d < span; d++) sum += shade[iz * KNOWN + ix + d] ? 1 : 0;
                rows[iz * side + ix] = sum;
            }
        }
        float[] out = new float[side * side];
        for (int iz = 0; iz < side; iz++) {
            for (int ix = 0; ix < side; ix++) {
                int sum = 0;
                for (int d = 0; d < span; d++) sum += rows[(iz + d) * side + ix];
                out[iz * side + ix] = sum / (float) (span * span);
            }
        }
        return out;
    }

    @Override
    public void close() {
        worker.shutdownNow();
    }
}
