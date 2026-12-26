package com.stonebreak.world.fastlod;

import com.stonebreak.world.fastlod.FastLodManager.Entry;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The resident FastLOD nodes by 16x16-column region, kept beside the node map: a frame looks at a few dozen groups
 * instead of twenty thousand nodes. The logic thread adds and removes nodes; the render pass reads each group's
 * {@link Group#nodes} and keeps its own findings on it.
 */
public final class NodeGroups {

    /** log2 of a group's side in chunk columns. */
    public static final int SHIFT = 4;

    /** The nodes of one region. */
    public static final class Group {
        public final int x, z;
        private final List<Entry> members = new ArrayList<>();
        private Entry[] nodes;

        /** Render pass (GL thread): {@link #nodes} this was found for, and the octree coverage stamp. */
        public Entry[] steadyNodes;
        public long steadyStamp;
        /** Render pass: the nodes that draw while the group is steady (no fade under way). */
        public Entry[] steadyDrawn;

        private Group(int x, int z) {
            this.x = x;
            this.z = z;
        }

        /** The members now; the same array until one comes or goes. */
        public synchronized Entry[] nodes() {
            if (nodes == null) nodes = members.toArray(new Entry[0]);
            return nodes;
        }

        private synchronized void change(Entry entry, boolean add) {
            if (add) members.add(entry);
            else members.remove(entry);
            nodes = null;
        }

        private synchronized boolean isEmpty() {
            return members.isEmpty();
        }
    }

    private final Map<Long, Group> groups = new ConcurrentHashMap<>();

    void add(Entry entry) {
        int x = entry.key.chunkX() >> SHIFT, z = entry.key.chunkZ() >> SHIFT;
        groups.compute(key(x, z), (k, group) -> {
            Group g = group != null ? group : new Group(x, z);
            g.change(entry, true);
            return g;
        });
    }

    void remove(Entry entry) {
        groups.computeIfPresent(key(entry.key.chunkX() >> SHIFT, entry.key.chunkZ() >> SHIFT), (k, group) -> {
            group.change(entry, false);
            return group.isEmpty() ? null : group;
        });
    }

    void clear() {
        groups.clear();
    }

    /** Every region that holds nodes (a live view). */
    public Collection<Group> all() {
        return groups.values();
    }

    private static long key(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }
}
