package com.stonebreak.world.generation.diffusion.tgmpipe;

import com.openmason.engine.cenda.NativeApi;
import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.abi.TerrainModelAbi.sbg_tile_maker;
import com.stonebreak.frozen.FrozenTileMaker;
import com.stonebreak.world.generation.abi.TerrainAbi.sbtg_terrain_options;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * libstonebreak_terrain without a model, a GPU or the library: tiles made of their own coordinates. The same one serves the frozen Java
 * ({@link #frozen}) and libstonebreak ({@link #fill}), and notes what it is asked.
 */
public class FakeTerrain {

    public static final int SIZE = 16;

    public record Made(int rows, int cols, short[][] planes, Map<String, byte[]> surface) {
    }

    /** What was called, in order: "open ...", "warmup", "world 3", "tile ...", "release", "trim", "close". */
    public final List<String> calls = java.util.Collections.synchronizedList(new ArrayList<>());
    public volatile String info = "{\"model_id\":\"fake:nt1\",\"abi\":3}";
    public volatile String stats = "{\"tiles\":1,\"host_cache_bytes\":3145728}";
    /** Said instead of doing it. */
    public volatile String failOpen, failWarmup;
    private volatile int lanes = 1;

    public Made tile(int lane, int world, long seed, int x, int z, int lod) {
        return made(seed * 31 + world * 7L + lod, x, z, SIZE, SIZE);
    }

    /** Some tiles have rivers, carving and channels, some have none of them. */
    public static Made made(long seed, int x, int z, int rows, int cols) {
        SplittableRandom r = new SplittableRandom(seed * 0x9E3779B97F4A7C15L ^ ((long) x << 32 | z & 0xFFFFFFFFL));
        int cells = rows * cols;
        short[][] p = new short[7][cells];
        short[] biomes = {1, 1, 1, 8, 29, 108, 41, 44, 46, 48, 3, 5, 6, 15, 17, 19, 26, 31, 33, 115, 205, 206, 999};
        boolean rivers = r.nextBoolean(), flows = r.nextBoolean(), carves = r.nextBoolean();
        int patch = 1 + r.nextInt(6);
        short[] patches = new short[cells];
        for (int i = 0; i < cells; i++) patches[i] = biomes[r.nextInt(biomes.length)];
        for (int i = 0; i < cells; i++) {
            int biome = patches[(i / cols / patch) * cols + i % cols / patch];
            p[1][i] = (short) biome;
            boolean sea = biome == 41 || biome == 44 || biome == 46 || biome == 48;
            p[0][i] = (short) (r.nextInt(20) == 0 ? r.nextInt(-400, 700) : 64 + r.nextInt(-4, 12));
            p[2][i] = (short) (sea ? r.nextInt(10) == 0 ? 60 + r.nextInt(8) : 64 : r.nextInt(8) == 0 ? 70 : -1);
            boolean river = rivers && r.nextInt(5) == 0;
            p[3][i] = (short) (river ? 50 + r.nextInt(5) : -1);
            p[4][i] = (short) (river ? 58 + r.nextInt(5) : -1);
            p[5][i] = (short) (flows && r.nextInt(4) == 0 ? r.nextInt(-2, 10) : -1);
            p[6][i] = (short) (carves ? r.nextInt(1 << 16) : 0);
        }
        Map<String, byte[]> surface = new LinkedHashMap<>();
        for (String name : List.of("scree", "canopy_cover", "a_later_one", "surface_roughness")) {
            if (r.nextInt(3) == 0) continue;
            byte[] plane = new byte[cells];
            if (r.nextInt(4) == 0) java.util.Arrays.fill(plane, (byte) 255);
            else r.nextBytes(plane);
            surface.put(name, plane);
        }
        return new Made(rows, cols, p, surface);
    }

    private void world(int index, String json) {
        calls.add("world " + index + " " + json);
    }

    private void warmup() {
        calls.add("warmup");
        if (failWarmup != null) throw new IllegalStateException(failWarmup);
    }

    private String opening(String engine, String folder, int device, String kernels, String nvrtc, long hostCache, long poolKeep) {
        calls.add("open " + engine + " " + folder + " cuda:" + device + " " + kernels + " " + nvrtc + " " + hostCache + " " + poolKeep);
        lanes = 1;
        return failOpen;
    }

    private Made making(int lane, int world, long seed, int x, int z, int lod) {
        calls.add("tile " + world + " " + seed + " " + x + " " + z + " " + lod);
        return tile(lane, world, seed, x, z, lod);
    }

    // ---- for the frozen Java ------------------------------------------------------------------------------------------------------

    public FrozenTileMaker.Opener frozen() {
        return (engine, folder, device, kernels, nvrtc, hostCache, poolKeep) -> {
            String why = opening(engine.toString(), folder.toString(), device, kernels.toString(), nvrtc.toString(), hostCache, poolKeep);
            if (why != null) throw new IllegalStateException("sbtg_terrain_open: " + why);
            return new FrozenTileMaker() {
                @Override public int lanes() { return lanes; }
                @Override public int setLanes(int n) {
                    if (n > 1 && lanes == 1) {
                        calls.add("lanes " + n);
                        lanes = n;
                    }
                    return lanes;
                }
                @Override public String info() { return info; }
                @Override public void warmup() {
                    try {
                        FakeTerrain.this.warmup();
                    } catch (IllegalStateException e) {
                        throw new IllegalStateException("sbtg_terrain_warmup (-2): " + e.getMessage());
                    }
                }
                @Override public void setWorld(int index, String json) { world(index, json); }
                @Override public Tile tile(int lane, int world, long seed, int x, int z, int lod) {
                    try {
                        Made m = making(lane, world, seed, x, z, lod);
                        return new Tile(m.rows, m.cols, m.planes, m.surface);
                    } catch (IllegalStateException e) {
                        throw new IllegalStateException((lane == 0 ? "sbtg_terrain_tile" : "sbtg_terrain_tile_lane") + " (-2): " + e.getMessage());
                    }
                }
                @Override public String stats() { return stats; }
                @Override public void release() { calls.add("release"); }
                @Override public void trim() { calls.add("trim"); }
                @Override public void close() { calls.add("close"); }
            };
        };
    }

    // ---- for libstonebreak ----------------------------------------------------------------------------------------------------------

    private record Held(Arena arena, Made made, MemorySegment planes, List<MemorySegment> names, List<MemorySegment> surface) {
    }

    private final Arena arena = Arena.ofShared();
    private final Map<Long, Held> held = new ConcurrentHashMap<>();
    private final AtomicLong ids = new AtomicLong(0x1000);
    private final ThreadLocal<MemorySegment> error = ThreadLocal.withInitial(() -> arena.allocateFrom("none"));

    private int attempt(Runnable what) {
        try {
            what.run();
            return 0;
        } catch (Throwable t) {
            error.set(arena.allocateFrom(String.valueOf(t.getMessage())));
            return -2;
        }
    }

    private int tile(MemorySegment out, int lane, int world, long seed, int x, int z, int lod) {
        return attempt(() -> {
            Made m = making(lane, world, seed, x, z, lod);
            Arena own = Arena.ofShared();
            int cells = m.rows * m.cols;
            MemorySegment planes = own.allocate(2L * m.planes.length * cells, 2);
            for (int p = 0; p < m.planes.length; p++) MemorySegment.copy(m.planes[p], 0, planes, ValueLayout.JAVA_SHORT, 2L * p * cells, cells);
            List<MemorySegment> names = new ArrayList<>(), surface = new ArrayList<>();
            m.surface.forEach((name, plane) -> {
                names.add(own.allocateFrom(name));
                surface.add(own.allocateFrom(ValueLayout.JAVA_BYTE, plane));
            });
            long id = ids.incrementAndGet();
            held.put(id, new Held(own, m, planes, names, surface));
            out.reinterpret(8).set(ValueLayout.ADDRESS, 0, MemorySegment.ofAddress(id));
        });
    }

    /** A {@code sbg_tile_maker} of these functions, good while this object is used. */
    public void fill(MemorySegment m) {
        MemorySegment self = MemorySegment.ofAddress(0x10);
        sbg_tile_maker.set_last_error(m, TerrainModelAbi.sbg_maker_last_error_fn.pointer(error::get, arena));
        sbg_tile_maker.set_open(m, TerrainModelAbi.sbg_maker_open_fn.pointer((engine, folder, options) -> {
            MemorySegment o = options.reinterpret(sbtg_terrain_options.BYTES);
            String why = opening(NativeApi.text(engine), NativeApi.text(folder), sbtg_terrain_options.get_device(o),
                NativeApi.text(sbtg_terrain_options.get_cache_dir(o)), NativeApi.text(sbtg_terrain_options.get_nvrtc_path(o)),
                sbtg_terrain_options.get_host_cache_bytes(o), sbtg_terrain_options.get_pool_host_keep_bytes(o));
            if (why == null) return self;
            error.set(arena.allocateFrom(why));
            return MemorySegment.NULL;
        }, arena));
        sbg_tile_maker.set_close(m, TerrainModelAbi.sbg_maker_close_fn.pointer(t -> calls.add("close"), arena));
        sbg_tile_maker.set_info(m, TerrainModelAbi.sbg_maker_info_fn.pointer(t -> arena.allocateFrom(info), arena));
        sbg_tile_maker.set_warmup(m, TerrainModelAbi.sbg_maker_warmup_fn.pointer(t -> attempt(this::warmup), arena));
        sbg_tile_maker.set_set_world(m, TerrainModelAbi.sbg_maker_set_world_fn.pointer((t, i, json) -> attempt(() -> world(i, NativeApi.text(json))), arena));
        sbg_tile_maker.set_set_lanes(m, TerrainModelAbi.sbg_maker_set_lanes_fn.pointer((t, n) -> {
            calls.add("lanes " + n);
            lanes = n;
            return 0;
        }, arena));
        sbg_tile_maker.set_lanes(m, TerrainModelAbi.sbg_maker_lanes_fn.pointer(t -> lanes, arena));
        sbg_tile_maker.set_tile(m, TerrainModelAbi.sbg_maker_tile_fn.pointer((t, w, s, x, z, l, out) -> tile(out, 0, w, s, x, z, l), arena));
        sbg_tile_maker.set_tile_lane(m, TerrainModelAbi.sbg_maker_tile_lane_fn.pointer((t, n, w, s, x, z, l, out) -> tile(out, n, w, s, x, z, l), arena));
        sbg_tile_maker.set_planes(m, TerrainModelAbi.sbg_maker_planes_fn.pointer((t, planes, rows, cols) -> {
            Held h = held.get(t.address());
            planes.reinterpret(4).set(ValueLayout.JAVA_INT, 0, h.made.planes.length);
            rows.reinterpret(4).set(ValueLayout.JAVA_INT, 0, h.made.rows);
            cols.reinterpret(4).set(ValueLayout.JAVA_INT, 0, h.made.cols);
            return h.planes;
        }, arena));
        sbg_tile_maker.set_surface_count(m, TerrainModelAbi.sbg_maker_surface_count_fn.pointer(t -> held.get(t.address()).names.size(), arena));
        sbg_tile_maker.set_surface_name(m, TerrainModelAbi.sbg_maker_surface_name_fn.pointer((t, i) -> held.get(t.address()).names.get(i), arena));
        sbg_tile_maker.set_surface(m, TerrainModelAbi.sbg_maker_surface_fn.pointer((t, i) -> held.get(t.address()).surface.get(i), arena));
        sbg_tile_maker.set_tile_free(m, TerrainModelAbi.sbg_maker_tile_free_fn.pointer(t -> held.remove(t.address()).arena.close(), arena));
        sbg_tile_maker.set_stats(m, TerrainModelAbi.sbg_maker_stats_fn.pointer((t, out, cap) -> {
            byte[] s = stats.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            if (cap > s.length) out.reinterpret(cap).setString(0, stats);
            return s.length;
        }, arena));
        sbg_tile_maker.set_release(m, TerrainModelAbi.sbg_maker_release_fn.pointer(t -> attempt(() -> calls.add("release")), arena));
        sbg_tile_maker.set_trim(m, TerrainModelAbi.sbg_maker_trim_fn.pointer(t -> attempt(() -> calls.add("trim")), arena));
    }

    /** Tiles libstonebreak has not given back. */
    public int open() {
        return held.size();
    }
}
