package com.stonebreak.ui.debug;

import com.stonebreak.ui.DebugOverlay;

import java.util.ArrayList;
import java.util.List;

/**
 * Synthetic F3 snapshots for the #301 fidelity cases: fixed numbers and a fixed frame graph, every card
 * and line shape (bar tones, meters, value tones, two-line values, sections). Not a test class.
 *
 * <ul>
 *   <li>{@code cards}: a smooth ~144 FPS run and the everyday cards;</li>
 *   <li>{@code with-budgets}: a hitchy run (amber and red frames), a monitored UI document card and a
 *       nearly full VRAM bar, so the right column is long enough to wrap on small viewports.</li>
 * </ul>
 */
public final class DebugOverlayFixtures {

    private DebugOverlayFixtures() {
    }

    public static final List<String> VARIANTS = List.of("cards", "with-budgets");

    public static DebugOverlay.Snapshot snapshot(String variant) {
        boolean hitchy = "with-budgets".equals(variant);
        return new DebugOverlay.Snapshot(frame(hitchy), cards(hitchy));
    }

    /** A deterministic frame history: ~6.9 ms frames with a gentle wobble, plus hitches when asked. */
    static DebugOverlay.Frame frame(boolean hitchy) {
        FrameTimeHistory h = new FrameTimeHistory();
        for (int i = 0; i < FrameTimeHistory.CAPACITY; i++) {
            double ms = 6.9 + 0.6 * Math.sin(i * 0.37) + 0.3 * Math.sin(i * 1.9);
            if (hitchy && i % 47 == 20) {
                ms = 24.0;
            }
            if (hitchy && i == 250) {
                ms = 58.0;
            }
            h.record(ms / 1000.0);
        }
        return new DebugOverlay.Frame(h.stats(), h.recentMillis(DebugOverlay.GRAPH_SAMPLES));
    }

    static List<DebugCard> cards(boolean hitchy) {
        List<DebugCard> out = new ArrayList<>();
        out.add(new DebugCard("player", "Player", DebugCard.Column.LEFT)
            .row("XYZ", "120.52  64.00  -38.11").row("Block", "120  64  -39").row("Cube", "24 0 25 in 3 2 -2")
            .row("Facing", "North (-Z)").row("Standing on", "SNOWY_DIRT")
            .section("Target").row("Block", "STONE at 121 63 -41 (2.4 m), face UP"));
        out.add(new DebugCard("terrain", "Terrain", DebugCard.Column.LEFT)
            .row("Surface", "sky 64 / top 64").row("Column", "ready", DebugCard.Tone.GOOD)
            .row("Biome", "SNOWY_PEAKS").row("Height", "63 / carved 63").row("Water level", "-")
            .row("Scale", "Standard").row("Noise", "native (Cenda FastNoise2)", DebugCard.Tone.DIM));
        out.add(new DebugCard("world", "World", DebugCard.Column.LEFT)
            .row("Time", "08:42  ·  day 3").row("Moon", "Waxing Gibbous 78%")
            .row("View", "256 blocks, 8 up/down").row("Nav", "2 searches, 0 queued")
            .section("Streaming").row("Cubes", "18,432 loaded, 12 pending")
            .row("Pipeline", "gen 41/s, mesh 38/s, upload 37/s, 0.8 ms/frame upload budget, 3 deferred")
            .row("Tick", "0.41 ms"));
        out.add(new DebugCard("memory", "Memory (JVM)", DebugCard.Column.RIGHT)
            .usageBar(1_745_000_000L, 4_000_000_000L, "1.62 GB / 3.73 GB")
            .section("Heap").meter("Young Gen", "812.4 MB", 0.20).meter("Old Gen", "905.1 MB", 0.23)
            .section("Non-heap").row("Metaspace", "88.0 MB").row("Code: non-nmethods", "41.7 MB")
            .row("Total", "129.7 MB")
            .section("Native buffers").row("direct", "212.0 MB  ·  1840").row("mapped", "0 B  ·  0")
            .section("GC").row("Collections", "214").row("Time spent", "1832 ms").row("Loaded classes", "18044"));
        out.add(new DebugCard("vram", "Video Memory", DebugCard.Column.RIGHT)
            .usageBar(hitchy ? 7_600_000_000L : 2_300_000_000L, 8_000_000_000L,
                hitchy ? "7.08 GB / 7.45 GB" : "2.14 GB / 7.45 GB")
            .row("Plan 'default'", hitchy ? "96% of 7.00 GB" : "31% of 7.00 GB",
                hitchy ? DebugCard.Tone.BAD : DebugCard.Tone.GOOD)
            .section("By category").meter("Chunk Meshes", "1.42 GB  ·  6120", 0.62)
            .meter("Shadow Maps", "512.0 MB  ·  4", 0.22).meter("Tex Atlas", "96.0 MB  ·  2", 0.04)
            .section("System").row("All processes", "3.10 GB / 7.45 GB"));
        out.add(new DebugCard("rendering", "Rendering", DebugCard.Column.RIGHT)
            .row("Mesh builds", "41,208 built, 3 pending").row("Draws", "412 cubes, 38 regions")
            .meter("Particles", "1,204 / 8,192  ·  0.31 ms", 0.15));
        out.add(new DebugCard("graphics", "Graphics", DebugCard.Column.RIGHT)
            .row("GPU", "NVIDIA GeForce RTX 5090/PCIe/SSE2").row("Vendor", "NVIDIA Corporation")
            .row("OpenGL", "4.6.0 NVIDIA 600.12"));
        if (hitchy) {
            out.add(new DebugCard("ui", "UI Documents", DebugCard.Column.RIGHT)
                .section("hud (hud)").row("Lua / frame", "0.210 / 0.50 ms")
                .row("Lua frame max", "2.400 / 2.00 ms", DebugCard.Tone.BAD).row("Lua heap", "2.1 MB / 8.0 MB")
                .row("Overruns", "3", DebugCard.Tone.WARN));
        }
        return out;
    }
}
