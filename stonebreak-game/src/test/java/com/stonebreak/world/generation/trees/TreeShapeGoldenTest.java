package com.stonebreak.world.generation.trees;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

import com.stonebreak.blocks.BlockType;

/**
 * The oak, elm and pine a sapling grows, each pinned by a golden it shares with the native generator's tree
 * (native/tests/shade_test.cpp {@code checkTreeGoldens}), so saplings keep growing the worldgen trees cell for cell.
 * Changing either side of a tree fails that side until both are changed and the constants updated together.
 * The dry oak has its own ({@link DryOakTreeTest}).
 */
class TreeShapeGoldenTest {

    private static final int TREES = 64;

    @FunctionalInterface
    private interface Shape {
        void place(TreeBlockSink out, int x, int y, int z);
    }

    /** Folds {@link #TREES} trees, cells relative to the base in (x, y, z) order, and checks the tree's own bounds. */
    private static void check(String name, Shape shape, BlockType log, BlockType leaves, int radius, int maxHeight,
                              int maxLogHeight, int goldenCells, long golden) {
        long h = 0xCBF29CE484222325L;
        int n = 0;
        for (int i = 0; i < TREES; i++) {
            int x = i * 37 - 1000;
            int y = 60 + i;
            int z = 500 - i * 53;
            Map<Long, BlockType> cells = new TreeMap<>();
            shape.place((bx, by, bz, type) -> cells.put(
                (bx - x + 64L) << 32 | (by - y + 64L) << 16 | (bz - z + 64L), type), x, y, z);
            assertEquals(log, cells.get(64L << 32 | 64L << 16 | 64L), name + ": a log at the base");
            for (Map.Entry<Long, BlockType> e : cells.entrySet()) {
                int dx = (int) (e.getKey() >> 32) - 64;
                int dy = (int) (e.getKey() >> 16 & 0xFFFF) - 64;
                int dz = (int) (e.getKey() & 0xFFFF) - 64;
                boolean wood = e.getValue() == log;
                assertTrue(wood || e.getValue() == leaves, name + " places " + e.getValue().name());
                assertTrue(Math.abs(dx) <= radius && Math.abs(dz) <= radius && dy >= 0 && dy <= maxHeight,
                    name + " leaves its bounds at " + dx + "," + dy + "," + dz);
                assertTrue(!wood || dy < maxLogHeight, name + " log above its headroom at " + dy);
                for (int v : new int[] {dx, dy, dz, wood ? 1 : 0}) h = (h ^ (v & 0xFFFFFFFFL)) * 0x100000001B3L;
                n++;
            }
        }
        assertEquals(goldenCells + " " + Long.toHexString(golden), n + " " + Long.toHexString(h), name + " golden");
    }

    @Test
    void saplingTreesMatchTheNativeGeneratorsGoldens() {
        assertAll(
            () -> check("oak", RegularTree::place, BlockType.WOOD, BlockType.LEAVES, RegularTree.LEAF_RADIUS,
                RegularTree.MAX_HEIGHT, RegularTree.MAX_TRUNK, 5125, 0xD9A0F8AD08FD77A4L),
            () -> check("elm", ElmTree::place, BlockType.ELM_WOOD_LOG, BlockType.ELM_LEAVES, ElmTree.LEAF_RADIUS,
                ElmTree.MAX_HEIGHT, ElmTree.MAX_LOG_HEIGHT, 11059, 0xF5C9D40B9F5A4904L),
            () -> check("pine", PineTree::place, BlockType.PINE, BlockType.PINE_LEAVES, PineTree.LEAF_RADIUS,
                PineTree.MAX_HEIGHT, PineTree.MAX_TRUNK, 4387, 0xD727535E6C9BE507L));
    }
}
