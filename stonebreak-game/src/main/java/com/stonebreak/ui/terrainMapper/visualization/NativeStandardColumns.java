package com.stonebreak.ui.terrainMapper.visualization;

import com.stonebreak.ui.terrainMapper.visualization.impl.diffusion.RiverVisualizer;
import com.stonebreak.world.generation.NativeCubeGenerator;
import com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset;
import com.stonebreak.world.generation.NativeTerrain;
import com.stonebreak.world.generation.TerrainGeneratorType;
import com.stonebreak.world.generation.diffusion.TerrainTile;

import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * The Standard world's own columns for the terrain mapper: the native generator ({@code libstonebreak_worldgen})
 * built for one seed at one {@link TerrainScalePreset} (a new world's Standard shape and features), asked one column at
 * a time through {@code sbw_preview_column} (a single column evaluation, no 32x32 tile and no carving). Every
 * {@link PreviewChannel} comes from the one call: height, water, biome and river flow exactly as a world created with
 * these settings gets them, plus the shape's own fields (continentalness, ranges, ruggedness) and the climate the
 * biome selector reads.
 *
 * <p>Two views of the same world: {@link #columns()} reads the world's real columns (the river / lake lattice applied:
 * rivers, lake beds, lakes grown into the sea; an 8,192-block region is built the first time a view touches it) and is
 * used up close; {@link #overviewColumns()} reads the pointwise shape with sea vs lake (and lake beds) from the native
 * sea-only lattice - exactly the world's answer, so a lake never reads as sea until zoomed in - but no rivers, for far
 * zoom, where rivers are thinner than a sample and a full region per few pixels would cost seconds. The preview store
 * keys the two apart by spacing ({@link #OVERVIEW_MIN_SPACING}).
 *
 * <p>Sampled from the preview worker's parallel rows (the generator is safe for concurrent queries) while the
 * render thread may close it on a reseed or a scale change: every query holds a read lock, {@link #close}
 * the write lock, and a query after close answers {@link Float#NaN} instead of touching freed native memory.
 */
public final class NativeStandardColumns implements AutoCloseable {

    /** Spacings from here up read {@link #overviewColumns()} (rivers are a few blocks wide). */
    public static final int OVERVIEW_MIN_SPACING = 16;

    private final NativeTerrain terrain;
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private boolean closed;

    private NativeStandardColumns(NativeTerrain terrain) {
        this.terrain = terrain;
    }

    /**
     * The native Standard generator for {@code seed} at {@code scale}, or null when the library is missing or predates
     * {@code sbw_preview_column}.
     */
    public static NativeStandardColumns open(long seed, TerrainScalePreset scale) {
        if (!NativeTerrain.isAvailable() || !NativeCubeGenerator.hasPreviewColumn()) {
            return null;
        }
        try {
            return new NativeStandardColumns(NativeTerrain.create(seed, TerrainGeneratorType.STANDARD, scale, null));
        } catch (RuntimeException | LinkageError e) {
            System.err.println("[TerrainMapper] native Standard preview unavailable: " + e);
            return null;
        }
    }

    /** The world's own columns (rivers and lakes), for spacings below {@link #OVERVIEW_MIN_SPACING}. */
    public TerrainColumns columns() {
        return (x, z, out) -> sample(x, z, true, out);
    }

    /** The pointwise shape's columns with the world's sea / lakes (no rivers), for far zoom. */
    public TerrainColumns overviewColumns() {
        return (x, z, out) -> sample(x, z, false, out);
    }

    /** Surface height of the world's column (rivers and lakes applied), or NaN once closed. */
    public float height(int worldX, int worldZ) {
        float[] out = new float[PreviewChannel.COUNT];
        sample(worldX, worldZ, true, out);
        return out[PreviewChannel.HEIGHT.ordinal()];
    }

    /** One channel of the column ({@code hydro}: the world's own column, else the far-zoom column without rivers). */
    public float channel(PreviewChannel channel, int worldX, int worldZ, boolean hydro) {
        float[] out = new float[PreviewChannel.COUNT];
        sample(worldX, worldZ, hydro, out);
        return out[channel.ordinal()];
    }

    /** Fills every channel of {@code out} (NaN everywhere once closed). */
    void sample(int worldX, int worldZ, boolean hydro, float[] out) {
        int[] ints = new int[4];
        float[] fields = new float[NativeCubeGenerator.PREVIEW_FIELDS];
        ReentrantReadWriteLock.ReadLock read = lock.readLock();
        read.lock();
        try {
            if (closed) {
                java.util.Arrays.fill(out, Float.NaN);
                return;
            }
            terrain.nativeGenerator().previewColumn(worldX, worldZ, hydro, ints, fields);
        } finally {
            read.unlock();
        }
        int height = ints[0];
        int water = ints[1] == NativeCubeGenerator.NO_WATER ? TerrainTile.NO_WATER : ints[1];
        int flow = ints[3];
        out[PreviewChannel.HEIGHT.ordinal()] = height;
        out[PreviewChannel.WATER.ordinal()] = water;
        out[PreviewChannel.BIOME.ordinal()] = ints[2];
        out[PreviewChannel.RIVER.ordinal()] = riverCode(height, water, flow);
        out[PreviewChannel.CONTINENT.ordinal()] = fields[NativeCubeGenerator.PREVIEW_CONTINENT];
        out[PreviewChannel.RANGES.ordinal()] = fields[NativeCubeGenerator.PREVIEW_RANGES];
        out[PreviewChannel.RUGGEDNESS.ordinal()] = fields[NativeCubeGenerator.PREVIEW_RUGGEDNESS];
        out[PreviewChannel.TEMPERATURE.ordinal()] = fields[NativeCubeGenerator.PREVIEW_TEMPERATURE];
        out[PreviewChannel.MOISTURE.ordinal()] = fields[NativeCubeGenerator.PREVIEW_MOISTURE];
    }

    /**
     * The Rivers mode's code for a Standard column: its flow octant where the lattice runs a river, still water where
     * water stands above the ground (sea, lakes), dry otherwise. Standard rivers carve no tunnels, so no undercut or
     * overhang codes.
     */
    static int riverCode(int height, int water, int flow) {
        boolean wet = water != TerrainTile.NO_WATER && water > height;
        return RiverVisualizer.code(wet ? water : TerrainTile.NO_WATER, TerrainTile.NO_TUNNEL, TerrainTile.NO_TUNNEL,
                wet ? flow : -1);
    }

    @Override
    public void close() {
        ReentrantReadWriteLock.WriteLock write = lock.writeLock();
        write.lock();
        try {
            if (!closed) {
                closed = true;
                terrain.close();
            }
        } finally {
            write.unlock();
        }
    }

    /**
     * The factor the native generator multiplies block coordinates by to reach the 1:4 shape space its shape
     * and climate fields are evaluated in ({@code column.cpp}: {@code shapeScale = horizontal metres per block / 60},
     * so 1:2 terrain is twice as wide in blocks as 1:4).
     */
    public static double shapeScale(TerrainScalePreset scale) {
        TerrainScalePreset s = scale == null ? TerrainScalePreset.ONE_TO_FOUR : scale;
        return s.horizontalMetresPerBlock() / 60.0;
    }
}
