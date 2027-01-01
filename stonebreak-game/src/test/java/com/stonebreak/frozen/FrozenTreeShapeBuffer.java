package com.stonebreak.frozen;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import com.stonebreak.blocks.BlockType;


/** The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit. */
public final class FrozenTreeShapeBuffer implements FrozenTreeBlockSink {

    private static final int[][] ORTHOGONALS = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
    };

    private final Map<Cell, BlockType> blocks = new LinkedHashMap<>();

    @Override
    public void placeBlock(int worldX, int worldY, int worldZ, BlockType blockType) {
        blocks.put(new Cell(worldX, worldY, worldZ), blockType);
    }

    /**
     * Writes every buffered block to {@code out}, except leaves that cannot reach a log
     * within the decay radius. Returns how many leaves were pruned.
     */
    public int flushAnchored(FrozenTreeBlockSink out) {
        Set<Cell> anchored = anchoredFoliage();
        int pruned = 0;
        for (Map.Entry<Cell, BlockType> e : blocks.entrySet()) {
            Cell k = e.getKey();
            BlockType type = e.getValue();
            if (type.isLeaves() && !anchored.contains(k)) {
                pruned++;
                continue;
            }
            out.placeBlock(k.x(), k.y(), k.z(), type);
        }
        return pruned;
    }

    /** Multi-source BFS from every log through logs and leaves, depth-capped at the decay radius. */
    private Set<Cell> anchoredFoliage() {
        Set<Cell> reached = new HashSet<>();
        ArrayDeque<Cell> frontier = new ArrayDeque<>();
        for (Map.Entry<Cell, BlockType> e : blocks.entrySet()) {
            if (e.getValue().isLog()) {
                reached.add(e.getKey());
                frontier.add(e.getKey());
            }
        }
        for (int depth = 0; depth < 6 && !frontier.isEmpty(); depth++) {
            int layer = frontier.size();
            for (int i = 0; i < layer; i++) {
                Cell node = frontier.poll();
                int x = node.x();
                int y = node.y();
                int z = node.z();
                for (int[] d : ORTHOGONALS) {
                    Cell n = new Cell(x + d[0], y + d[1], z + d[2]);
                    BlockType t = blocks.get(n);
                    if (t != null && (t.isLeaves() || t.isLog()) && reached.add(n)) {
                        frontier.add(n);
                    }
                }
            }
        }
        return reached;
    }

    /** A buffered cell: a full triple (no packed keys, #447). */
    private record Cell(int x, int y, int z) {
    }
}
