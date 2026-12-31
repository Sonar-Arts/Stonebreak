package com.stonebreak.world.generation.diffusion.tgmpipe;

import com.openmason.engine.cenda.NativeLibraryLocator;
import com.stonebreak.world.generation.abi.TerrainAbi;
import com.stonebreak.world.generation.abi.TerrainAbi.sbtg_terrain_options;
import com.stonebreak.world.generation.abi.WorldgenLibraries;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@code libstonebreak_terrain}'s standalone pipeline ({@code sbtg_terrain_*}, called through {@link TerrainAbi}, generated from
 * {@code stonebreak-game/native/include/stonebreak/terrain.h}): the DaedalusTGM tile pipeline in-process on Open
 * Mason's engine runtime (Cenda {@code ci_*}), no Python. One instance = one engine runtime; its lanes
 * ({@link #setLanes}) are tile builders on their own CUDA streams that {@link NativeTerrainService} drives from one worker
 * thread each (calls on one lane are serialised natively).
 */
final class NativeTerrain implements AutoCloseable {

    private static final Path LIBRARY_PATH = NativeLibraryLocator.locate(WorldgenLibraries.TERRAIN);
    private static final String UNAVAILABLE_REASON =
            LIBRARY_PATH == null ? "libstonebreak_terrain not found" : TerrainAbi.API.failure();

    /**
     * Lanes: {@code n} tile builders on their own streams that run concurrently (one thread each) and share the models
     * and window caches; tiles are bit-identical whatever lane builds them. Before {@link #warmup()}.
     * Returns the lane count now in effect.
     */
    int setLanes(int n) {
        if (n > 1 && lanes() == 1) {
            check(TerrainAbi.sbtg_terrain_set_lanes(handle, n), "sbtg_terrain_set_lanes");
        }
        return lanes();
    }

    int lanes() {
        return TerrainAbi.sbtg_terrain_lanes(handle);
    }

    /** Null when the library loaded with the expected ABI, else why not. */
    static String unavailableReason() {
        return UNAVAILABLE_REASON;
    }

    static Path libraryPath() {
        return LIBRARY_PATH;
    }

    /** A finished tile: {@code planes[p][row * cols + col]} and the surface channels by wire name (uint8). */
    record Tile(int rows, int cols, short[][] planes, Map<String, byte[]> surface) {
    }

    private final MemorySegment handle;
    private final String info;

    private NativeTerrain(MemorySegment handle) {
        this.handle = handle;
        this.info = TerrainAbi.sbtg_terrain_info(handle).reinterpret(Long.MAX_VALUE).getString(0);
    }

    /**
     * Opens the pipeline: {@code cendaLib} = the engine library (libcenda_kernels with ci ABI 2), {@code nativeDir} =
     * the model's release export (manifest.json + .cim networks). Host-memory limits: {@code hostCacheBytes} = budget for window
     * cache values held in host memory, over every cache and lane (0 = unlimited); {@code poolHostKeepBytes} = pinned
     * blocks each lane's pool keeps for reuse (0 = the library's 128 MiB).
     */
    static NativeTerrain open(Path cendaLib, Path nativeDir, int device, Path kernelCache, Path nvrtc,
                              long hostCacheBytes, long poolHostKeepBytes) {
        if (UNAVAILABLE_REASON != null) {
            throw new IllegalStateException(UNAVAILABLE_REASON);
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment opts = sbtg_terrain_options.allocate(arena);
            sbtg_terrain_options.set_device(opts, device);
            sbtg_terrain_options.set_cache_dir(opts, kernelCache == null ? MemorySegment.NULL
                    : arena.allocateFrom(kernelCache.toString()));
            sbtg_terrain_options.set_nvrtc_path(opts, nvrtc == null ? MemorySegment.NULL : arena.allocateFrom(nvrtc.toString()));
            sbtg_terrain_options.set_host_cache_bytes(opts, Math.max(0L, hostCacheBytes));
            sbtg_terrain_options.set_pool_host_keep_bytes(opts, Math.max(0L, poolHostKeepBytes));
            MemorySegment h = TerrainAbi.sbtg_terrain_open(arena.allocateFrom(cendaLib.toString()),
                    arena.allocateFrom(nativeDir.toString()), opts);
            if (h.equals(MemorySegment.NULL)) {
                throw new IllegalStateException("sbtg_terrain_open: " + lastError());
            }
            return new NativeTerrain(h);
        }
    }

    private static String lastError() {
        return TerrainAbi.sbtg_last_error().reinterpret(Long.MAX_VALUE).getString(0);
    }

    /** {"model_id", "abi", "device", "manifest", "methods"}. */
    String info() {
        return info;
    }

    void warmup() {
        check(TerrainAbi.sbtg_terrain_warmup(handle), "sbtg_terrain_warmup");
    }

    void setWorld(int index, String worldJson) {
        try (Arena arena = Arena.ofConfined()) {
            check(TerrainAbi.sbtg_terrain_set_world(handle, index, arena.allocateFrom(worldJson)), "sbtg_terrain_set_world");
        }
    }

    /** A tile on {@code lane}: calls on different lanes run concurrently, on one lane they are serialised. */
    Tile tile(int lane, int world, long seed, int tileX, int tileZ, int lod) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(ValueLayout.ADDRESS);
            if (lane == 0) {
                check(TerrainAbi.sbtg_terrain_tile(handle, world, seed, tileX, tileZ, lod, out), "sbtg_terrain_tile");
            } else {
                check(TerrainAbi.sbtg_terrain_tile_lane(handle, lane, world, seed, tileX, tileZ, lod, out),
                        "sbtg_terrain_tile_lane");
            }
            MemorySegment tile = out.get(ValueLayout.ADDRESS, 0);
            try {
                MemorySegment dims = arena.allocate(ValueLayout.JAVA_INT, 3);
                MemorySegment data = TerrainAbi.sbtg_tile_planes(tile, dims,
                        dims.asSlice(4), dims.asSlice(8));
                int planes = dims.getAtIndex(ValueLayout.JAVA_INT, 0);
                int rows = dims.getAtIndex(ValueLayout.JAVA_INT, 1);
                int cols = dims.getAtIndex(ValueLayout.JAVA_INT, 2);
                int cells = rows * cols;
                MemorySegment all = data.reinterpret((long) planes * cells * 2);
                short[][] p = new short[planes][cells];
                for (int k = 0; k < planes; k++) {
                    MemorySegment.copy(all, ValueLayout.JAVA_SHORT.withOrder(ByteOrder.nativeOrder()),
                            (long) k * cells * 2, p[k], 0, cells);
                }
                Map<String, byte[]> surface = new LinkedHashMap<>();
                int n = TerrainAbi.sbtg_tile_surface_count(tile);
                for (int i = 0; i < n; i++) {
                    String name = TerrainAbi.sbtg_tile_surface_name(tile, i).reinterpret(Long.MAX_VALUE).getString(0);
                    MemorySegment plane = TerrainAbi.sbtg_tile_surface(tile, i).reinterpret(cells);
                    byte[] b = new byte[cells];
                    MemorySegment.copy(plane, ValueLayout.JAVA_BYTE, 0, b, 0, cells);
                    surface.put(name, b);
                }
                return new Tile(rows, cols, p, surface);
            } finally {
                TerrainAbi.sbtg_tile_free(tile);
            }
        }
    }

    String stats() {
        try (Arena arena = Arena.ofConfined()) {
            int n = TerrainAbi.sbtg_terrain_stats(handle, MemorySegment.NULL, 0);
            MemorySegment buf = arena.allocate(n + 1L);
            TerrainAbi.sbtg_terrain_stats(handle, buf, n + 1);
            return buf.getString(0);
        } catch (Throwable t) {
            return "{}";
        }
    }

    /**
     * Drops every cached window and hands every pooled block back to the driver (models stay loaded; tiles afterwards
     * are identical, only slower until the caches refill). Waits for tiles in progress. For an idle pipeline.
     */
    void release() {
        check(TerrainAbi.sbtg_terrain_release(handle), "sbtg_terrain_release");
    }

    /** Hands every lane's unused pooled blocks back to the driver; cached windows stay (nothing is recomputed). */
    void trim() {
        check(TerrainAbi.sbtg_terrain_trim(handle), "sbtg_terrain_trim");
    }

    private static void check(int r, String what) {
        if (r != 0) {
            throw new IllegalStateException(what + " (" + r + "): " + lastError());
        }
    }

    @Override
    public void close() {
        TerrainAbi.sbtg_terrain_close(handle);
    }
}
