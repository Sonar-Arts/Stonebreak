package com.stonebreak.core.dev;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.openmason.engine.diagnostics.GpuMemoryTracker;
import com.openmason.engine.rendering.frame.FrameProfiler;
import com.openmason.engine.voxel.world.LodStats;
import com.openmason.engine.voxel.world.StreamStats;
import com.stonebreak.core.Game;
import com.stonebreak.core.GameState;
import com.stonebreak.core.Main;
import com.stonebreak.rendering.gameWorld.TerrainRenderStats;
import com.stonebreak.rendering.gameWorld.regions.ChunkRegionRenderer;
import com.stonebreak.world.World;
import org.lwjgl.opengl.GL11;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * One performance measurement of a scripted scene ({@code Testing/perf.sh} drives it; the scene itself is the
 * usual {@code autoworld} / {@code autoview} / {@code autotime} / {@code autoweather} hooks plus {@link PerfStage}):
 * once the world has settled - nothing generating, meshing, uploading or building LOD for a while - records a window of
 * CPU + GPU times per scope, then a window of pipeline statistics, takes a picture, writes everything as JSON and
 * closes the game. Inert without {@code -Dstonebreak.perf}.
 *
 * <ul>
 *   <li>{@code stonebreak.perf=<out.json>}</li>
 *   <li>{@code stonebreak.perf.seconds=<s>} the time window (8), {@code .work=<s>} the statistics window (1)</li>
 *   <li>{@code stonebreak.perf.settle=<s>} over how long the world must have been quiet (2), {@code .settleMax=<s>} after how
 *       long to measure anyway, reported as {@code settled:false} (45)</li>
 *   <li>{@code stonebreak.perf.move=turn:<deg/s> | fly:<blocks/s>:<heading deg>} camera motion while measuring</li>
 *   <li>{@code stonebreak.perf.shot=<file.png>}</li>
 *   <li>{@code stonebreak.perf.stage=...} see {@link PerfStage}</li>
 * </ul>
 */
public final class PerfBench {

    private enum Phase { WORLD, SETTLE, TIME, WORK, SHOT, DONE }

    private static final String OUT = System.getProperty("stonebreak.perf");
    private static final PerfBench INSTANCE = OUT == null || OUT.isBlank() ? null : new PerfBench();

    private final double seconds = number("seconds", 8);
    private final double workSeconds = number("work", 1);
    private final double settleSeconds = number("settle", 2);
    private final double settleMax = number("settleMax", 45);
    private final String[] move = System.getProperty("stonebreak.perf.move", "still").split(":");
    private final String shot = System.getProperty("stonebreak.perf.shot");

    private FrameProfiler profiler;
    private Phase phase = Phase.WORLD;
    private long phaseStart;
    private long worldStart;
    private long lastFrame;
    private double busyShare = 1;
    private long lastActivity = -1;
    private double settledAfter;
    private double shotAge = -1;
    private boolean settled;
    private String lastBusy = "";
    private String timeReport = "{}";
    private String workReport = "{}";

    private PerfBench() {
    }

    /** The bench, or null when none was asked for. */
    public static PerfBench get() {
        return INSTANCE;
    }

    /** Pictures are taken at a multiple of this age of the world. */
    private static final double SHOT_STEP_SECONDS = 5;

    private static double number(String name, double fallback) {
        String value = System.getProperty("stonebreak.perf." + name);
        return value == null || value.isBlank() ? fallback : Double.parseDouble(value.trim());
    }

    /** Creates the profiler; before the renderer, with the GL context current. */
    public void initialize() {
        profiler = new FrameProfiler();
        Perf.attach(profiler);
    }

    /** The first thing in a frame. */
    public void frameStart() {
        profiler.frame();
    }

    /** What the camera adds to its scripted pose now: {dx, dz, dyaw}; zeros unless the time window is running. */
    public double[] motion() {
        if (phase != Phase.TIME || move.length < 2) return new double[3];
        double t = (System.nanoTime() - phaseStart) / 1e9;
        double rate = Double.parseDouble(move[1]) * t;
        if ("turn".equals(move[0])) return new double[] {0, 0, rate};
        double heading = Math.toRadians(move.length > 2 ? Double.parseDouble(move[2]) : 0);
        return new double[] {rate * Math.cos(heading), rate * Math.sin(heading), 0};
    }

    /** The last thing before the swap: moves the measurement on. */
    public void frameEnd(int width, int height) {
        count();
        long now = System.nanoTime();
        double inPhase = (now - phaseStart) / 1e9;
        switch (phase) {
            case WORLD -> {
                World world = Game.getWorld();
                if (Game.getInstance().getState() == GameState.PLAYING && world != null && PerfStage.build(world)) {
                    worldStart = lastFrame = now;
                    enter(Phase.SETTLE, now);
                }
            }
            case SETTLE -> {
                String busy = busy(Game.getWorld());
                if (busy != null) lastBusy = busy;
                // A living world always has the odd leaf or LOD job: quiet = busy in few of the recent frames.
                double dt = (now - lastFrame) / 1e9;
                busyShare += ((busy != null ? 1 : 0) - busyShare) * Math.min(1, dt / settleSeconds * 3);
                settled = busyShare < 0.05;
                if (settled || inPhase >= settleMax) {
                    settledAfter = (now - worldStart) / 1e9;
                    System.gc(); // the loading garbage is not the window's
                    profiler.start(FrameProfiler.Kind.TIME);
                    enter(Phase.TIME, System.nanoTime());
                }
            }
            case TIME -> {
                if (inPhase < seconds) return;
                profiler.stop();
                timeReport = profiler.report();
                if (workSeconds > 0) profiler.start(FrameProfiler.Kind.WORK);
                enter(Phase.WORK, now);
            }
            case WORK -> {
                if (inPhase < workSeconds) return;
                if (workSeconds > 0) {
                    profiler.stop();
                    workReport = profiler.report();
                }
                enter(Phase.SHOT, now);
            }
            case SHOT -> {
                // Clouds, water and the arm move with time: two runs are comparable only at the same age of the world.
                if (shotAge < 0) shotAge = Math.ceil((now - worldStart) / 1e9 / SHOT_STEP_SECONDS) * SHOT_STEP_SECONDS;
                if ((now - worldStart) / 1e9 < shotAge) return;
                if (shot != null && !shot.isBlank()) DevScreenshot.capture(shot, width, height);
                write(width, height);
                enter(Phase.DONE, now);
                Main.requestClose();
            }
            case DONE -> { }
        }
        lastFrame = now;
    }

    private void enter(Phase next, long now) {
        System.out.println("[perf] " + next + " after " + Math.round((now - worldStart) / 1e8) / 10.0 + " s in the world, epoch ms " + System.currentTimeMillis());
        phase = next;
        phaseStart = now;
    }

    /**
     * What still changes in the client world (streaming, meshing, uploads or LOD builds since the last frame), or
     * null when it is quiet.
     */
    private String busy(World world) {
        if (world == null) return "no world";
        StreamStats stream = world.streamStats();
        if (stream != null && !stream.workIdle()) return "streaming " + stream;
        var lod = world.getFastLodManager();
        long activity = stream == null ? 0 : stream.meshedTotal();
        if (lod != null) {
            if (!lod.isSettled()) return "LOD ring";
            LodStats octree = lod.octree() == null ? null : lod.octree().stats();
            if (octree != null) {
                if (!octree.idle()) return "octree LOD " + octree;
                activity += octree.meshesBuiltTotal();
            }
        }
        ChunkRegionRenderer regions = ChunkRegionRenderer.peek();
        if (regions != null) activity += regions.uploadsTotal() + regions.dropsTotal();
        boolean changed = activity != lastActivity;
        lastActivity = activity;
        return changed ? "mesh uploads" : null;
    }

    private void count() {
        if (!profiler.recording()) return;
        TerrainRenderStats.Snapshot terrain = TerrainRenderStats.last();
        profiler.count("visible_cubes", terrain.visibleCubes());
        ChunkRegionRenderer regions = ChunkRegionRenderer.peek();
        if (regions != null) {
            profiler.count("terrain_commands", regions.publishedCommands() + regions.publishedGpuCommands());
            profiler.count("terrain_region_draws", regions.publishedRegionDraws() + regions.publishedGpuRegionDraws());
        }
    }

    private void write(int width, int height) {
        ObjectMapper json = new ObjectMapper();
        ObjectNode out = json.createObjectNode();
        out.put("gl_renderer", GL11.glGetString(GL11.GL_RENDERER)).put("gl_version", GL11.glGetString(GL11.GL_VERSION));
        out.put("width", width).put("height", height);
        out.put("settled", settled).put("settled_after_s", settledAfter).put("last_busy", lastBusy).put("shot_age_s", shotAge);
        out.put("state", String.valueOf(Game.getInstance().getState()));
        try {
            out.set("time", json.readTree(timeReport));
            out.set("work", json.readTree(workReport));
            var vram = out.putObject("vram_kib");
            GpuMemoryTracker tracker = GpuMemoryTracker.getInstance();
            for (GpuMemoryTracker.Category c : GpuMemoryTracker.Category.values()) {
                if (tracker.getBytes(c) > 0) vram.put(c.name().toLowerCase(java.util.Locale.ROOT), tracker.getBytes(c) >> 10);
            }
            vram.put("total", tracker.getTotalBytes() >> 10);
            ChunkRegionRenderer regions = ChunkRegionRenderer.peek();
            if (regions != null) {
                var layers = out.putObject("terrain_layers_kib");
                String[] names = {"atlas", "water", "stamp", "translucent"};
                for (int i = 0; i < names.length; i++) layers.put(names[i], regions.layerBytes(i) >> 10);
            }
            Runtime vm = Runtime.getRuntime();
            out.put("heap_used_mib", (vm.totalMemory() - vm.freeMemory()) >> 20);
            Files.writeString(Path.of(OUT), json.writerWithDefaultPrettyPrinter().writeValueAsString(out));
            System.out.println("[perf] wrote " + OUT);
        } catch (IOException e) {
            System.err.println("[perf] could not write " + OUT + ": " + e.getMessage());
        }
    }
}
