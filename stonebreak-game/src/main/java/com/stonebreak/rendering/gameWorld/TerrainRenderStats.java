package com.stonebreak.rendering.gameWorld;

import com.openmason.engine.voxel.terrain.TerrainCubes;
import com.stonebreak.rendering.gameWorld.fastlod.FastLodRegionBatcher;
import com.stonebreak.rendering.gameWorld.regions.NearTerrain;

import java.util.ArrayList;
import java.util.List;

/**
 * The terrain renderer's F3 rows (cubic runtime): published once per frame by {@link WorldRenderer} on the
 * GL thread, read by the debug overlay ({@link #rows()} = label/value pairs, ready to print). Replaces the
 * column-era "Chunk Draws" accounting.
 */
public final class TerrainRenderStats {

    private static volatile Snapshot last = new Snapshot(0, 0, 0L, 0, 0L, false, false);

    /** One frame's numbers. */
    public record Snapshot(int visibleCubes, int missingReported, long missingTotal, int proxiesDrawn, long walkNanos,
                           boolean handover, boolean walkActive) {
    }

    private TerrainRenderStats() {
    }

    static void publish(Snapshot snapshot) {
        last = snapshot;
    }

    public static Snapshot last() {
        return last;
    }

    /** F3 rows: {label, value}. Empty when the cube renderer never ran. */
    public static List<String[]> rows() {
        List<String[]> rows = new ArrayList<>();
        NearTerrain near = NearTerrain.peek();
        if (near == null) {
            return rows;
        }
        Snapshot s = last;
        TerrainCubes.Stats held = near.stats();
        rows.add(new String[] {"Cube Meshes", String.format("%d resident, %d visible, %d/%d/%d/%d regions",
            held.cubes(), s.visibleCubes(), held.regions(TerrainCubes.Layer.SOLID), held.regions(TerrainCubes.Layer.STAMP),
            held.regions(TerrainCubes.Layer.TRANSLUCENT), held.regions(TerrainCubes.Layer.WATER))});
        rows.add(new String[] {"Cube Draws", String.format("%d cmds / %d region draws (CPU)", held.commands(), held.draws())});
        if (held.gpuCull() > 0) {
            rows.add(new String[] {"GPU Cull", String.format("%d cmds / %d regions / %d pre-culled",
                held.gpuCommands(), held.gpuDraws(), held.regionsSkipped())});
        }
        rows.add(new String[] {"Visibility", s.walkActive()
            ? String.format("walk %.2f ms, %d missing (%d reported), %d proxies", s.walkNanos() / 1e6,
                s.missingTotal(), s.missingReported(), s.proxiesDrawn())
            : "frustum only (no cv_visible_cubes walk)"});
        rows.add(new String[] {"Hi-Z", hizRow(held)});
        rows.add(new String[] {"Handover", s.handover()
            ? String.format("on, %d cubes hidden (column not READY)", held.hidden())
            : "off (every resident cube draws)"});
        FastLodRegionBatcher lod = FastLodRegionBatcher.active();
        if (lod != null) {
            rows.add(new String[] {"LOD Draws", String.format("%d cmds / %d region draws",
                lod.publishedCommands(), lod.publishedRegionDraws())});
        }
        rows.addAll(com.stonebreak.rendering.gameWorld.fastlod.OctreeLodRenderer.rows());
        rows.add(new String[] {"Cube Uploads", String.format("%d uploads, %d drops, %d failed",
            held.uploads(), held.drops(), held.failures())});
        return rows;
    }

    /** The F3 Hi-Z value: meshes hidden of those tested, and drawn in each round (the GPU's counters, a few frames old). */
    static String hizRow(TerrainCubes.Stats held) {
        if (held.gpuCull() <= 0) return "off (CPU multidraw path, needs GL 4.3)";
        if (!held.occlusion()) return "off (-Dstonebreak.hiz=off or -Dopenmason.hiz=off)";
        if (held.occlusionSkipped()) return "on, no pyramid (multisampled target)";
        if (held.gpuFrame() < 0) {
            return String.format("on, %d/%d cmds early/late, no GPU counters yet", held.earlyCommands(), held.lateCommands());
        }
        return String.format("%d/%d occluded, %d+%d drawn", held.occluded(), held.tested(), held.earlyDrawn(), held.lateDrawn());
    }
}
