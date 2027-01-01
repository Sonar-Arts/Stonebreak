package com.stonebreak.world.generation.trees;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.stonebreak.blocks.BlockType;

/**
 * The Shade's dry oak (DryOakTree): its shape is pinned by a golden it shares with the native generator's
 * {@code dryOakTree} (native/tests/shade_test.cpp {@code checkTreeGoldens}), so a sapling keeps growing the worldgen
 * tree cell for cell. Changing either tree fails one side until both are changed and the constants updated together.
 */
class DryOakTreeTest {

    /** 64 trees at {@link #base}, their cells relative to the base sorted by (x, y, z), folded by {@link #fold}. */
    static final long GOLDEN = 0x130570DD9C5218D4L;
    static final int GOLDEN_CELLS = 6938;
    private static final int TREES = 64;

    private record Cell(int x, int y, int z) {
    }

    private static int[] base(int i) {
        return new int[] {i * 37 - 1000, 60 + i, 500 - i * 53};
    }

    /** One FNV-1a-style step per int (the native side folds the same 32-bit values). */
    private static long fold(long h, int v) {
        return (h ^ (v & 0xFFFFFFFFL)) * 0x100000001B3L;
    }

    private static Map<Cell, BlockType> grow(int x, int y, int z) {
        Map<Cell, BlockType> cells = new HashMap<>();
        SaplingTree.DRY_OAK.place((bx, by, bz, type) -> cells.put(new Cell(bx - x, by - y, bz - z), type), x, y, z);
        return cells;
    }

    @Test
    void theShapeMatchesTheNativeGeneratorsGolden() {
        long h = 0xCBF29CE484222325L;
        int n = 0;
        for (int i = 0; i < TREES; i++) {
            int[] b = base(i);
            List<Map.Entry<Cell, BlockType>> cells = new ArrayList<>(grow(b[0], b[1], b[2]).entrySet());
            cells.sort(Comparator.comparingInt((Map.Entry<Cell, BlockType> e) -> e.getKey().x())
                .thenComparingInt(e -> e.getKey().y()).thenComparingInt(e -> e.getKey().z()));
            for (Map.Entry<Cell, BlockType> e : cells) {
                h = fold(h, e.getKey().x());
                h = fold(h, e.getKey().y());
                h = fold(h, e.getKey().z());
                h = fold(h, e.getValue() == BlockType.DRY_OAK_LOG ? 1 : 0);
                n++;
            }
        }
        assertEquals(GOLDEN_CELLS, n, "cells of the golden trees");
        assertEquals(GOLDEN, h, "golden fingerprint (Long.toHexString: " + Long.toHexString(h) + ")");
    }

    @Test
    void everyTreeStaysInItsBoundsLeafyAndInOnePiece() {
        for (int i = 0; i < 400; i++) {
            Map<Cell, BlockType> cells = grow(i * 13 - 2000, 70, i * 29 + 300);
            boolean leafy = false;
            for (Map.Entry<Cell, BlockType> e : cells.entrySet()) {
                Cell c = e.getKey();
                assertTrue(Math.abs(c.x()) <= SaplingTree.DRY_OAK.reach && Math.abs(c.z()) <= SaplingTree.DRY_OAK.reach, "reach " + c);
                assertTrue(c.y() >= 0 && c.y() <= 12, "height " + c);
                assertTrue(e.getValue() == BlockType.DRY_OAK_LOG || e.getValue() == BlockType.DRY_OAK_LEAVES);
                leafy |= e.getValue() == BlockType.DRY_OAK_LEAVES;
            }
            assertTrue(leafy, "never fully bare");
            assertEquals(BlockType.DRY_OAK_LOG, cells.get(new Cell(0, 0, 0)), "a log at the base");
            // every log joined to the base through logs (sapling growth cuts limbs off at an obstacle by this)
            Set<Cell> joined = new HashSet<>(List.of(new Cell(0, 0, 0)));
            ArrayDeque<Cell> frontier = new ArrayDeque<>(joined);
            int[][] steps = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
            while (!frontier.isEmpty()) {
                Cell c = frontier.poll();
                for (int[] d : steps) {
                    Cell n = new Cell(c.x() + d[0], c.y() + d[1], c.z() + d[2]);
                    if (cells.get(n) == BlockType.DRY_OAK_LOG && joined.add(n)) frontier.add(n);
                }
            }
            long logs = cells.values().stream().filter(t -> t == BlockType.DRY_OAK_LOG).count();
            assertEquals(logs, joined.size(), "tree " + i + ": every log joined to the trunk");
        }
    }
}
