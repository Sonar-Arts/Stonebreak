package com.stonebreak.core.dev;

import com.openmason.engine.rendering.frame.FrameGraph;
import com.openmason.engine.rendering.frame.FrameProfiler;

/**
 * The game's profiler scopes: names around the parts of a frame, timed on the CPU and the GPU by the engine's
 * {@link FrameProfiler} while {@link PerfBench} records a window, and nothing at all otherwise (no profiler exists
 * without {@code -Dstonebreak.perf}). Scopes nest; a pass of the world's frame graph is a scope by itself
 * ({@link #pass()}), so only its interesting parts need a name, spelled {@code pass.part}.
 *
 * <p>GL thread only.
 */
public final class Perf {

    private static FrameProfiler profiler;
    private static FrameGraph.Listener passes;

    private Perf() {
    }

    static void attach(FrameProfiler p) {
        profiler = p;
        passes = p == null ? null : p.passListener();
    }

    /** The listener that times frame graph passes, or null when nothing is profiled. */
    public static FrameGraph.Listener pass() {
        return passes;
    }

    public static void begin(String scope) {
        if (profiler != null) profiler.begin(scope);
    }

    /** Closes the innermost scope, which must be {@code scope}. */
    public static void end(String scope) {
        if (profiler != null) profiler.end(scope);
    }

    /** Adds to this frame's counter {@code name}. */
    public static void count(String name, double value) {
        if (profiler != null) profiler.count(name, value);
    }
}
