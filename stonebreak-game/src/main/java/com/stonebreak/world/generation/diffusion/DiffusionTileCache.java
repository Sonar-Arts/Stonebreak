package com.stonebreak.world.generation.diffusion;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.abi.TerrainModelAbi.sbg_tile_source;
import com.stonebreak.world.generation.ClimateLayout;
import com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset;
import com.stonebreak.world.generation.diffusion.tgmpipe.TGMPipe;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The tiles of one seed and level of detail, as the terrain mapper's previews read them: {@code sbg_tiles} of libstonebreak, which finds the tile of
 * a column, keeps the last used ones and asks the {@link TGMPipe} for the others. A world's own tiles never come to Java.
 */
public final class DiffusionTileCache implements TerrainTileSource, AutoCloseable {

    /** {@code sbg_tiles*}; it goes with this object. */
    private final MemorySegment tiles;

    /**
     * Tiles of a new world at {@code scale} with the climate {@code layout}.
     *
     * @param lod world blocks per sample (a power of two). Above 1, every coordinate given is in SAMPLE units (world blocks / lod): the terrain
     *            mapper zoomed out.
     */
    public DiffusionTileCache(long seed, int lod, int priority, TerrainScalePreset scale, ClimateLayout layout) {
        MemorySegment made = TerrainModelAbi.sbg_tiles_create(TGMPipe.getInstance().model(), seed, lod, priority, scale.ordinal(), layout.ordinal(), -1, 0);
        if (made.equals(MemorySegment.NULL)) throw new IllegalArgumentException(GameLibrary.error());
        tiles = made.reinterpret(Arena.ofAuto(), TerrainModelAbi::sbg_tiles_destroy);
    }

    /** Waits for it. @throws TileRequestCancelledException when this is closed meanwhile */
    @Override
    public TerrainTile getTile(int worldX, int worldZ) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(ValueLayout.ADDRESS.byteSize());
            TGMPipeException.check(TerrainModelAbi.sbg_tiles_get(tiles, worldX, worldZ, out));
            return new TerrainTile(out.get(ValueLayout.ADDRESS, 0));
        }
    }

    @Override
    public <T> T lend(Function<MemorySegment, T> call) {
        try (Scratch s = Scratch.open()) {
            MemorySegment source = s.bytes(sbg_tile_source.BYTES);
            sbg_tile_source.set_tiles(source, tiles);
            sbg_tile_source.set_at(source, MemorySegment.NULL);
            sbg_tile_source.set_user(source, MemorySegment.NULL);
            return call.apply(source);
        } finally {
            java.lang.ref.Reference.reachabilityFence(this);
        }
    }

    /** Runs {@code work} with every tile it waits for asked for at {@code priority} or later: for what can wait behind the cubes being made. */
    public static <T> T deferred(int priority, Supplier<T> work) {
        TerrainModelAbi.sbg_tiles_defer(priority);
        try {
            return work.get();
        } finally {
            TerrainModelAbi.sbg_tiles_defer_end();
        }
    }

    /** Gives up what is asked for; who waits for it gets a {@link TileRequestCancelledException}. */
    @Override
    public void close() {
        TerrainModelAbi.sbg_tiles_close(tiles);
    }
}
