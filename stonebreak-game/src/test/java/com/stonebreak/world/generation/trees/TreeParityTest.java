package com.stonebreak.world.generation.trees;

import com.stonebreak.frozen.FrozenCypressTree;
import com.stonebreak.frozen.FrozenDryOakTree;
import com.stonebreak.frozen.FrozenElmTree;
import com.stonebreak.frozen.FrozenPineTree;
import com.stonebreak.frozen.FrozenRegularTree;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Every cell of the trees of libstonebreak, and the order they are written in, against the Java before it (#480). */
class TreeParityTest {

    private interface Old {
        void place(com.stonebreak.frozen.FrozenTreeBlockSink out, int x, int y, int z);
    }

    private static final Old[] OLD = {FrozenRegularTree::place, FrozenElmTree::place, FrozenPineTree::place, FrozenCypressTree::place, FrozenDryOakTree::place};

    @Test
    void theSameTreesAtTheSamePlaces() {
        Random r = new Random(480);
        for (SaplingTree tree : SaplingTree.values()) {
            int grown = 0;
            for (int i = 0; i < 1500; i++) {
                int span = i % 3 == 0 ? 100 : i % 3 == 1 ? 1_000_000 : 2_000_000_000;
                int x = r.nextInt(-span, span);
                int z = r.nextInt(-span, span);
                int y = i % 10 == 0 ? r.nextInt(600, 645) : r.nextInt(-384, 640);
                List<SaplingTree.Cell> old = new ArrayList<>();
                OLD[tree.ordinal()].place((bx, by, bz, type) -> old.add(new SaplingTree.Cell(bx, by, bz, type.getId())), x, y, z);
                assertEquals(old, tree.cells(x, y, z), tree + " at " + x + " " + y + " " + z);
                if (!old.isEmpty()) grown++;
            }
            assertTrue(grown > 1200 && grown < 1500, "trees and places without one: " + grown);
        }
    }
}
