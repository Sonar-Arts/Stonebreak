package com.stonebreak.world.generation.diffusion;

import com.openmason.engine.cenda.NativeApi;
import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.GenerationAbi.sbg_profiles;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.abi.TerrainModelAbi.sbg_tile;
import com.stonebreak.abi.TerrainModelAbi.sbg_tile_rule;
import com.stonebreak.abi.TerrainModelAbi.sbg_tile_source;
import com.stonebreak.world.generation.ClimateLayout;
import com.stonebreak.world.generation.HeightCurveVersion;
import com.stonebreak.world.generation.NativeCubeGenerator.ColumnProfiles;
import com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset;
import com.stonebreak.world.generation.abi.WorldgenAbi.sbw_column_profile;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * libstonebreak's tile cache ({@code sbg_tiles}) over tiles a test makes itself. Everything it needs goes with {@link #close}.
 */
public final class NativeTiles implements AutoCloseable {

    /** Called for each tile the cache wants; what it gives is the answer, whenever it comes, and is the cache's then. */
    @FunctionalInterface
    public interface Fetcher {
        CompletableFuture<MemorySegment> fetch(long seed, int x, int z, int lod, int priority);
    }

    private final Arena arena = Arena.ofShared();
    public final MemorySegment tiles;
    private final Map<Long, CompletableFuture<MemorySegment>> open = new ConcurrentHashMap<>();

    public NativeTiles(Fetcher fetcher, long seed, int lod, int priority, int size, int keep) {
        MemorySegment fetch = TerrainModelAbi.sbg_tile_fetch_fn.pointer((user, request, s, x, z, l, p) -> {
            try {
                CompletableFuture<MemorySegment> tile = fetcher.fetch(s, x, z, l, p);
                open.put(request, tile);
                tile.whenComplete((t, e) -> {
                    open.remove(request);
                    if (e == null) {
                        TerrainModelAbi.sbg_tile_answer(request, t);
                        TerrainModelAbi.sbg_tile_release(t);
                    } else try (Arena a = Arena.ofConfined()) {
                        TerrainModelAbi.sbg_tile_refuse(request, TerrainModelAbi.SBG_TILE_FAILED, a.allocateFrom(String.valueOf(e.getMessage())));
                    }
                });
            } catch (Throwable t) {
                t.printStackTrace();
            }
        }, arena);
        MemorySegment unwanted = TerrainModelAbi.sbg_tile_unwanted_fn.pointer((user, request) -> {
            CompletableFuture<MemorySegment> tile = open.get(request);
            if (tile != null) tile.completeExceptionally(new TileRequestCancelledException("unwanted"));
        }, arena);
        MemorySegment made = TerrainModelAbi.sbg_tiles_create_from(fetch, unwanted, MemorySegment.NULL, seed, lod, priority, size, keep);
        if (made.equals(MemorySegment.NULL)) {
            arena.close();
            throw new IllegalArgumentException(GameLibrary.error());
        }
        tiles = made;
    }

    /** The tile's address, or what the call failed with. @throws TGMPipeException when there is none */
    public long get(int x, int z) {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment out = a.allocate(ValueLayout.ADDRESS);
            check(TerrainModelAbi.sbg_tiles_get(tiles, x, z, out));
            MemorySegment tile = out.get(ValueLayout.ADDRESS, 0);
            TerrainModelAbi.sbg_tile_release(tile);   // the cache has it still, or the test its own
            return tile.address();
        }
    }

    public CompletableFuture<Long> ask(int x, int z) {
        CompletableFuture<Long> f = new CompletableFuture<>();
        MemorySegment done = TerrainModelAbi.sbg_tile_done_fn.pointer((user, result, tile, why) -> {
            if (result == GameAbi.SBG_OK) {
                TerrainModelAbi.sbg_tile_release(tile);
                f.complete(tile.address());
            } else {
                f.completeExceptionally(error(result, NativeApi.text(why)));
            }
        }, arena);
        check(TerrainModelAbi.sbg_tiles_ask(tiles, x, z, done, MemorySegment.NULL));
        return f;
    }

    public void stop() {
        TerrainModelAbi.sbg_tiles_close(tiles);
    }

    public void keep(int n) {
        TerrainModelAbi.sbg_tiles_keep(tiles, n);
    }

    public void grow(int most) {
        TerrainModelAbi.sbg_tiles_grow(tiles, most);
    }

    public int kept() {
        return TerrainModelAbi.sbg_tiles_kept(tiles);
    }

    @Override
    public void close() {
        TerrainModelAbi.sbg_tiles_destroy(tiles);
        arena.close();
    }

    /** The columns a generator gets out of these tiles ({@code sbg_tile_profiles}); they go with this object. {@code far} may be null. */
    public ColumnProfiles columns(int lod, MemorySegment rule, FarLandCalls far) {
        MemorySegment profiles = sbg_profiles.allocate(arena);
        MemorySegment made = TerrainModelAbi.sbg_tile_profiles_create(source(arena), lod, rule, far == null ? MemorySegment.NULL : far.handle(), profiles);
        if (made.equals(MemorySegment.NULL)) throw new IllegalArgumentException(GameLibrary.error());
        made.reinterpret(arena, TerrainModelAbi::sbg_tile_profiles_destroy);
        MethodHandle fill = Linker.nativeLinker().downcallHandle(sbg_profiles.get_fill(profiles),
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS));
        MemorySegment user = sbg_profiles.get_user(profiles);
        return new ColumnProfiles() {
            @Override
            public boolean fill(long cx, long cz, int[] height, int[] water, int[] riverFloor, int[] riverRoof, byte[] biome, byte[] riverFlow, short[] carve) {
                throw new UnsupportedOperationException();
            }

            @Override
            public boolean fill(long cx, long cz, int[] height, int[] water, int[] riverFloor, int[] riverRoof, byte[] biome, byte[] riverFlow, short[] carve,
                                byte[] surface) {
                try (Arena a = Arena.ofConfined()) {
                    MemorySegment p = a.allocate(sbw_column_profile.BYTES, 8);
                    p.asSlice(sbw_column_profile.surface).fill((byte) 255);
                    if ((int) fill.invokeExact(user, cx, cz, p) != 1) return false;
                    for (var e : Map.of(sbw_column_profile.height, height, sbw_column_profile.water, water, sbw_column_profile.river_floor, riverFloor,
                        sbw_column_profile.river_roof, riverRoof).entrySet()) {
                        MemorySegment.copy(p, ValueLayout.JAVA_INT, e.getKey(), e.getValue(), 0, 1024);
                    }
                    MemorySegment.copy(p, ValueLayout.JAVA_BYTE, sbw_column_profile.biome, biome, 0, 1024);
                    MemorySegment.copy(p, ValueLayout.JAVA_BYTE, sbw_column_profile.river_flow, riverFlow, 0, 1024);
                    MemorySegment.copy(p, ValueLayout.JAVA_SHORT, sbw_column_profile.carve, carve, 0, 1024);
                    MemorySegment.copy(p, ValueLayout.JAVA_BYTE, sbw_column_profile.surface, surface, 0, surface.length);
                    return true;
                } catch (Throwable t) {
                    throw new IllegalStateException(t);
                }
            }
        };
    }

    // ---- for all that has to do with tiles ------------------------------------------------------------------------------------------

    public static RuntimeException error(int result, String why) {
        return result == TerrainModelAbi.SBG_TILE_CANCELLED ? new TileRequestCancelledException(why)
            : result == TerrainModelAbi.SBG_TILE_FAILED ? new TGMPipeException(why) : new IllegalStateException(why);
    }

    public static int check(int result) {
        if (result < 0) throw error(result, GameLibrary.error());
        return result;
    }

    /** A {@code sbg_tile} of ours; planes may be null. */
    public static MemorySegment tile(int tileX, int tileZ, int x0, int z0, int rows, int cols, byte[][] surface, short[]... planes) {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment t = a.allocate(sbg_tile.BYTES, 8);
            sbg_tile.set_tile_x(t, tileX);
            sbg_tile.set_tile_z(t, tileZ);
            sbg_tile.set_x0(t, x0);
            sbg_tile.set_z0(t, z0);
            sbg_tile.set_rows(t, rows);
            sbg_tile.set_cols(t, cols);
            for (int p = 0; p < planes.length; p++) {
                if (planes[p] != null) t.set(ValueLayout.ADDRESS, sbg_tile.height + 8L * p, a.allocateFrom(ValueLayout.JAVA_SHORT, planes[p]));
            }
            for (int s = 0; surface != null && s < surface.length; s++) {
                if (surface[s] != null) t.set(ValueLayout.ADDRESS, sbg_tile.surface + 8L * s, a.allocateFrom(ValueLayout.JAVA_BYTE, surface[s]));
            }
            MemorySegment made = TerrainModelAbi.sbg_tile_make(t);
            if (made.equals(MemorySegment.NULL)) throw new IllegalStateException(GameLibrary.error());
            return made;
        }
    }

    public static MemorySegment rule(Arena a, int reach, int band, boolean across, boolean shade, long seed) {
        MemorySegment r = sbg_tile_rule.allocate(a);
        sbg_tile_rule.set_beach_reach(r, reach);
        sbg_tile_rule.set_beach_band(r, band);
        sbg_tile_rule.set_across(r, across ? 1 : 0);
        sbg_tile_rule.set_shade(r, shade ? 1 : 0);
        sbg_tile_rule.set_seed(r, seed);
        return r;
    }

    // ---- the worlds the model makes tiles for; null is the default ------------------------------------------------------------------

    public static String config(TerrainScalePreset scale) {
        return config(scale, null, null);
    }

    public static String config(TerrainScalePreset scale, ClimateLayout layout) {
        return config(scale, layout, null);
    }

    public static String config(TerrainScalePreset scale, ClimateLayout layout, HeightCurveVersion curve) {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> TerrainModelAbi.sbg_tile_world_config(number(scale), number(layout), curve == null ? -1 : curve.number(), out, cap));
        }
    }

    public static int world(ClimateLayout layout, TerrainScalePreset scale) {
        return world(layout, scale, null);
    }

    public static int world(ClimateLayout layout, TerrainScalePreset scale, HeightCurveVersion curve) {
        return TerrainModelAbi.sbg_tile_world(number(scale), number(layout), curve == null ? -1 : curve.number());
    }

    private static int number(Enum<?> e) {
        return e == null ? -1 : e.ordinal();
    }

    public MemorySegment source(Arena a) {
        MemorySegment s = sbg_tile_source.allocate(a);
        sbg_tile_source.set_tiles(s, tiles);
        sbg_tile_source.set_at(s, MemorySegment.NULL);
        sbg_tile_source.set_user(s, MemorySegment.NULL);
        return s;
    }
}
