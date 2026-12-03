package com.stonebreak.ui.debug;

import java.lang.management.BufferPoolMXBean;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.management.MemoryUsage;
import java.util.List;

import static com.stonebreak.ui.debug.DebugFormat.formatBytes;
import static com.stonebreak.ui.debug.DebugFormat.shortPoolName;

/**
 * The "Memory" card (right column): heap usage bar, each heap pool as a meter of the heap's max,
 * non-heap pools, the direct/mapped buffer pools (where LWJGL native data lives) and GC counters,
 * all read from the platform MXBeans.
 */
public final class RamPanel implements DebugPanel {

    @Override
    public List<DebugCard> build() {
        Runtime runtime = Runtime.getRuntime();
        long maxBytes = runtime.maxMemory();
        long usedBytes = runtime.totalMemory() - runtime.freeMemory();

        DebugCard card = new DebugCard("memory", "Memory (JVM)", DebugCard.Column.RIGHT)
            .usageBar(usedBytes, maxBytes, formatBytes(usedBytes) + " / " + formatBytes(maxBytes));

        card.section("Heap");
        boolean anyHeap = false;
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getType() != MemoryType.HEAP) continue;
            MemoryUsage u = pool.getUsage();
            if (u == null) continue;
            card.meter(shortPoolName(pool.getName()), formatBytes(u.getUsed()),
                maxBytes > 0 ? (double) u.getUsed() / maxBytes : 0);
            anyHeap = true;
        }
        if (!anyHeap) card.row("(none reported)", "", DebugCard.Tone.DIM);

        card.section("Non-heap");
        long nonHeapTotal = 0;
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getType() != MemoryType.NON_HEAP) continue;
            MemoryUsage u = pool.getUsage();
            if (u == null) continue;
            nonHeapTotal += u.getUsed();
            card.row(shortPoolName(pool.getName()), formatBytes(u.getUsed()));
        }
        card.row("Total", formatBytes(nonHeapTotal));

        // Direct buffers: native memory the JVM owns but the GC doesn't manage; often 2nd after the heap.
        card.section("Native buffers");
        for (BufferPoolMXBean pool : ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class)) {
            long used = pool.getMemoryUsed();
            card.row(pool.getName(), formatBytes(used < 0 ? 0 : used) + "  ·  " + pool.getCount());
        }

        long gcCollections = 0;
        long gcTimeMs = 0;
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            long c = gc.getCollectionCount();
            long t = gc.getCollectionTime();
            if (c > 0) gcCollections += c;
            if (t > 0) gcTimeMs += t;
        }
        card.section("GC");
        card.row("Collections", String.valueOf(gcCollections));
        card.row("Time spent", gcTimeMs + " ms");
        card.row("Loaded classes", String.valueOf(ManagementFactory.getClassLoadingMXBean().getLoadedClassCount()));
        return List.of(card);
    }
}
