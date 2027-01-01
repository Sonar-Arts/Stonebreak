package com.stonebreak.world.generation.trees;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.GenerationAbi;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.BlockType;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;

import static com.stonebreak.abi.GenerationAbi.sbg_tree_cell.BYTES;

/** The trees libstonebreak grows from saplings, for tests that look at one or put one into a world. */
public enum SaplingTree {
    OAK(13, 3), ELM(18, 4), PINE(13, 2), CYPRESS(28, 7), DRY_OAK(13, 7);

    /** What sapling growth asks for before it grows one: {@code trees::extent}. */
    public final int maxHeight;
    public final int reach;

    SaplingTree(int maxHeight, int reach) {
        this.maxHeight = maxHeight;
        this.reach = reach;
    }

    @FunctionalInterface
    public interface Sink {
        void placeBlock(int x, int y, int z, BlockType block);
    }

    /** A cell in the world. */
    public record Cell(int x, int y, int z, int block) {
    }

    public void place(Sink out, int x, int y, int z) {
        for (Cell c : cells(x, y, z)) out.placeBlock(c.x, c.y, c.z, BlockType.getById(c.block));
    }

    public List<Cell> cells(int x, int y, int z) {
        try (Arena arena = Arena.ofConfined()) {
            int cap = 4096;
            MemorySegment out = GenerationAbi.sbg_tree_cell.allocate(arena, cap);
            int n = GameLibrary.check(GenerationAbi.sbg_tree_cells(GameContent.handle(), ordinal(), x, y, z, out, cap));
            if (n > cap) throw new IllegalStateException("a tree of " + n + " cells");
            List<Cell> cells = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                long at = i * BYTES;
                cells.add(new Cell(x + GenerationAbi.sbg_tree_cell.get_x(out, at), y + GenerationAbi.sbg_tree_cell.get_y(out, at),
                    z + GenerationAbi.sbg_tree_cell.get_z(out, at), GenerationAbi.sbg_tree_cell.get_block(out, at)));
            }
            return cells;
        }
    }
}
