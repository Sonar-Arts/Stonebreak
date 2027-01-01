package com.stonebreak.world.generation.diffusion;

import com.openmason.engine.cenda.NativeApi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.abi.TerrainModelAbi.sbg_tile_file;
import com.stonebreak.frozen.FrozenTileDiskCache;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Tiles on disk as libstonebreak keeps them ({@code sbg_tile_store}), with the frozen Java's words for a tile. */
public final class NativeTileStore implements AutoCloseable {
    private final MemorySegment store;

    public NativeTileStore(Path root, List<String> worlds, long bytes) {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment names = a.allocate(ValueLayout.ADDRESS, worlds.size());
            for (int i = 0; i < worlds.size(); i++) names.setAtIndex(ValueLayout.ADDRESS, i, a.allocateFrom(worlds.get(i)));
            store = TerrainModelAbi.sbg_tile_store_create(a.allocateFrom(root.toString()), names, worlds.size(), bytes);
            if (store.equals(MemorySegment.NULL)) throw new IllegalStateException(GameLibrary.error());
        }
    }

    public void put(int world, long seed, int x, int z, int lod, FrozenTileDiskCache.Entry e) {
        try (Arena a = Arena.ofConfined()) {
            int cells = e.rows() * e.cols(), planes = e.planes().length, channels = e.surface().size();
            MemorySegment t = sbg_tile_file.allocate(a), values = a.allocate(2L * planes * cells + 2, 2), surface = a.allocate((long) channels * cells + 1);
            MemorySegment names = a.allocate(ValueLayout.ADDRESS, channels + 1);
            for (int p = 0; p < planes; p++) MemorySegment.copy(e.planes()[p], 0, values, ValueLayout.JAVA_SHORT, 2L * p * cells, cells);
            int i = 0;
            for (var c : e.surface().entrySet()) {
                names.setAtIndex(ValueLayout.ADDRESS, i, a.allocateFrom(c.getKey()));
                MemorySegment.copy(c.getValue(), 0, surface, ValueLayout.JAVA_BYTE, (long) i++ * cells, cells);
            }
            sbg_tile_file.set_rows(t, e.rows());
            sbg_tile_file.set_cols(t, e.cols());
            sbg_tile_file.set_planes(t, planes);
            sbg_tile_file.set_channels(t, channels);
            sbg_tile_file.set_values(t, values);
            sbg_tile_file.set_names(t, names);
            sbg_tile_file.set_surface(t, surface);
            GameLibrary.check(TerrainModelAbi.sbg_tile_store_put(store, world, seed, x, z, lod, t));
        }
    }

    public FrozenTileDiskCache.Entry get(int world, long seed, int x, int z, int lod, int planes) {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment t = sbg_tile_file.allocate(a);
            if (GameLibrary.check(TerrainModelAbi.sbg_tile_store_get(store, world, seed, x, z, lod, planes, t)) != 0) return null;
            int rows = sbg_tile_file.get_rows(t), cols = sbg_tile_file.get_cols(t), cells = rows * cols, channels = sbg_tile_file.get_channels(t);
            short[][] p = new short[planes][];
            MemorySegment values = sbg_tile_file.get_values(t).reinterpret(2L * planes * cells), names = sbg_tile_file.get_names(t).reinterpret(8L * channels);
            for (int i = 0; i < planes; i++) p[i] = values.asSlice(2L * i * cells, 2L * cells).toArray(ValueLayout.JAVA_SHORT);
            Map<String, byte[]> surface = new LinkedHashMap<>();
            MemorySegment all = sbg_tile_file.get_surface(t).reinterpret((long) channels * cells);
            for (int i = 0; i < channels; i++) {
                surface.put(NativeApi.text(names.getAtIndex(ValueLayout.ADDRESS, i)), all.asSlice((long) i * cells, cells).toArray(ValueLayout.JAVA_BYTE));
            }
            return new FrozenTileDiskCache.Entry(rows, cols, p, surface);
        }
    }

    public String stats() {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> TerrainModelAbi.sbg_tile_store_stats(store, out, cap));
        }
    }

    @Override
    public void close() {
        TerrainModelAbi.sbg_tile_store_destroy(store);
    }
}
