package com.stonebreak.blocks;

import com.openmason.engine.cenda.NativeApi;
import com.stonebreak.abi.BlocksAbi;
import com.stonebreak.abi.BlocksAbi.sbg_cells;
import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.WorldAbi;
import com.stonebreak.world.World;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.function.Function;

/**
 * The cells a rule of libstonebreak's asks about ({@code sbg_cells}). A world's are in C++ already, and the rule reads them there; other cells
 * (tests, a stub of a world) are lent for one call, on the calling thread.
 */
public interface WorldCells {

    /** Null where there is not even air. */
    BlockType block(long x, long y, long z);

    /** The raw state, or null. */
    String state(long x, long y, long z);

    default float snowHeight(long x, long y, long z) {
        return 0f;
    }

    /** The level of the water, 0 to 8 (falling), or -1 for none. */
    default int water(long x, long y, long z) {
        return -1;
    }

    default void set(long x, long y, long z, BlockType block, String payload) {
        throw new UnsupportedOperationException("these cells are only read");
    }

    static WorldCells of(World world) {
        return new WorldCells() {
            @Override
            public BlockType block(long x, long y, long z) {
                return world.getBlockAt(x, y, z);
            }

            @Override
            public String state(long x, long y, long z) {
                return world.getRawBlockStateAt(x, y, z);
            }

            @Override
            public float snowHeight(long x, long y, long z) {
                return world.getSnowHeight(x, y, z);
            }

            @Override
            public int water(long x, long y, long z) {
                return world.getWaterLevelAt(x, y, z);
            }

            @Override
            public <T> T lend(Function<MemorySegment, T> call) {
                MemorySegment own = world.handle();
                if (own == null || world.isClosed()) return WorldCells.super.lend(call);
                T result = call.apply(WorldAbi.sbg_world_cells(own));
                com.stonebreak.world.WorldHost.rethrow();
                return result;
            }
        };
    }

    /** Runs {@code call} with a {@code sbg_cells} over these. What a cell throws is thrown again when the call is back. */
    default <T> T lend(Function<MemorySegment, T> call) {
        Lent before = Lent.NOW.get(), now = new Lent(this);
        Lent.NOW.set(now);
        T result;
        try {
            result = call.apply(Lent.CELLS);
        } finally {
            Lent.NOW.set(before);
        }
        if (now.failure != null) throw now.failure;
        return result;
    }

    /** What the native side calls: one set of functions for the process, over the cells this thread has lent. */
    final class Lent {
        private static final Logger LOGGER = LoggerFactory.getLogger(WorldCells.class);
        private static final ThreadLocal<Lent> NOW = new ThreadLocal<>();
        private static final MemorySegment CELLS = sbg_cells.allocate(Arena.global());

        static {
            Arena forever = Arena.global();
            sbg_cells.set_user(CELLS, MemorySegment.NULL);
            sbg_cells.set_block(CELLS, BlocksAbi.sbg_cell_block_fn.pointer((user, x, y, z) -> ask(-1, cells -> {
                BlockType block = cells.block(x, y, z);
                return block == null ? -1 : block.getId();
            }), forever));
            sbg_cells.set_state(CELLS, BlocksAbi.sbg_cell_state_fn.pointer((user, x, y, z, to) -> ask(0, cells -> {
                String raw = cells.state(x, y, z);
                if (raw == null) return 0;
                try (Scratch s = Scratch.open()) {
                    MemorySegment text = s.of(raw);
                    GameAbi.sbg_bytes_put(to, text, Scratch.length(text));
                }
                return 1;
            }), forever));
            sbg_cells.set_snow(CELLS, BlocksAbi.sbg_cell_snow_fn.pointer((user, x, y, z) -> ask(0f, cells -> cells.snowHeight(x, y, z)), forever));
            sbg_cells.set_water(CELLS, BlocksAbi.sbg_cell_water_fn.pointer((user, x, y, z) -> ask(-1, cells -> cells.water(x, y, z)), forever));
            sbg_cells.set_set(CELLS, BlocksAbi.sbg_cell_set_fn.pointer((user, x, y, z, block, payload) -> ask(null, cells -> {
                cells.set(x, y, z, BlockType.getById(block), NativeApi.text(payload));
                return null;
            }), forever));
        }

        private final WorldCells cells;
        private RuntimeException failure;

        private Lent(WorldCells cells) {
            this.cells = cells;
        }

        /** Nothing may be thrown into the native code. */
        private static <T> T ask(T otherwise, Function<WorldCells, T> question) {
            Lent now = NOW.get();
            try {
                return question.apply(now.cells);
            } catch (RuntimeException e) {
                if (now.failure == null) now.failure = e;
            } catch (Throwable t) {
                LOGGER.error("A cell could not be asked", t);
            }
            return otherwise;
        }
    }
}
