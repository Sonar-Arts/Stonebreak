package com.stonebreak.world.fastlod;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The FastLOD nodes by region: which group a node is in, and when a group's array changes. */
class NodeGroupsTest {

    private static FastLodManager.Entry node(int chunkX, int chunkZ) {
        return new FastLodManager.Entry(FastLodKey.of(FastLodLevel.L0, chunkX, chunkZ), null, 0f, 64f);
    }

    @Test
    void nodesShareAGroupBySixteenColumnsOnBothSidesOfZero() {
        NodeGroups groups = new NodeGroups();
        for (int[] at : new int[][] {{0, 0}, {15, 15}, {16, 0}, {-1, 0}, {-16, 15}, {-17, 0}}) groups.add(node(at[0], at[1]));
        List<String> found = groups.all().stream().map(g -> g.x + "," + g.z + ":" + g.nodes().length).sorted().toList();
        assertEquals(List.of("-1,0:2", "-2,0:1", "0,0:2", "1,0:1"), found);
    }

    @Test
    void theArrayStaysTheSameUntilANodeComesOrGoes() {
        NodeGroups groups = new NodeGroups();
        FastLodManager.Entry a = node(1, 1), b = node(2, 2);
        groups.add(a);
        NodeGroups.Group group = groups.all().iterator().next();
        FastLodManager.Entry[] one = group.nodes();
        assertSame(one, group.nodes());
        groups.add(b);
        assertNotSame(one, group.nodes());
        assertEquals(2, group.nodes().length);
        groups.remove(a);
        assertEquals(1, group.nodes().length);
        assertSame(b, group.nodes()[0]);
    }

    @Test
    void anEmptyGroupGoes() {
        NodeGroups groups = new NodeGroups();
        FastLodManager.Entry a = node(5, 5);
        groups.add(a);
        groups.remove(a);
        assertTrue(groups.all().isEmpty());
        groups.remove(a); // gone already: nothing to do
        groups.add(a);
        assertEquals(1, groups.all().size());
    }
}
