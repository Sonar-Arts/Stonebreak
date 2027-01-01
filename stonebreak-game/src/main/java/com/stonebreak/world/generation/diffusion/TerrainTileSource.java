package com.stonebreak.world.generation.diffusion;

import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.abi.TerrainModelAbi.sbg_tile_source;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.function.Function;

/**
 * Resolves the tile covering a world column. Production code always wires {@link DiffusionTileCache} (no fallback). Tests inject tiles of their own,
 * so that what is read out of them can be looked at without a model.
 */
public interface TerrainTileSource {
    TerrainTile getTile(int worldX, int worldZ);

    /** Runs {@code call} with a {@code sbg_tile_source} over these tiles. What {@link #getTile} throws is thrown again when the call is back. */
    default <T> T lend(Function<MemorySegment, T> call) {
        Lent before = Lent.NOW.get(), now = new Lent(this);
        Lent.NOW.set(now);
        T result;
        try (Scratch s = Scratch.open()) {
            MemorySegment source = s.bytes(sbg_tile_source.BYTES);
            sbg_tile_source.set_tiles(source, MemorySegment.NULL);
            sbg_tile_source.set_at(source, Lent.AT);
            sbg_tile_source.set_user(source, MemorySegment.NULL);
            result = call.apply(source);
        } catch (RuntimeException e) {
            throw now.failure != null ? now.failure : e;
        } finally {
            Lent.NOW.set(before);
        }
        if (now.failure != null) throw now.failure;
        return result;
    }

    /** What the native side calls: one function for the process, over the tiles this thread has lent. */
    final class Lent {
        private static final ThreadLocal<Lent> NOW = new ThreadLocal<>();
        private static final MemorySegment AT = TerrainModelAbi.sbg_tile_at_fn.pointer((user, x, z) -> NOW.get().at(x, z), Arena.global());

        private final TerrainTileSource source;
        /** The last tile, which has to be there until the native side has taken it. */
        private TerrainTile last;
        private RuntimeException failure;

        private Lent(TerrainTileSource source) {
            this.source = source;
        }

        private MemorySegment at(int x, int z) {
            try {
                last = source.getTile(x, z);
                return last.handle();
            } catch (Throwable t) {
                if (failure == null) failure = t instanceof RuntimeException r ? r : new IllegalStateException(t);
                return MemorySegment.NULL;
            }
        }
    }
}
