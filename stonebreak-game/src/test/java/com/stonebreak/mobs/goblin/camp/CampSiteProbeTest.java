package com.stonebreak.mobs.goblin.camp;

import com.openmason.engine.voxel.world.StreamCenter;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.mobs.entities.ai.nav.NavProfiles;
import com.stonebreak.mobs.goblin.Goblin;
import com.stonebreak.world.World;
import com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset;
import com.stonebreak.world.generation.NativeTerrain;
import com.stonebreak.world.generation.StandardTerrain;
import com.stonebreak.world.generation.TerrainGeneratorType;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Vector3d;
import org.joml.Vector3i;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Diagnostic survey (opt-in): runs the real camp search ({@link CampSiteFinder}) on generated land —
 * a 7x7 grid of start points 16 apart in each area — and prints, per point, how many cells each
 * site rule let through and what was chosen, then a summary per area (found / walk-in / dig, why
 * the rest failed, which blocks read as "built", the ground's top block and soil depth). Prints;
 * asserts nothing. Needs the worldgen natives.
 * <pre>
 * mvn test -pl stonebreak-game -am -Dtest=CampSiteProbeTest -Dsurefire.failIfNoSpecifiedTests=false  *     -Dstonebreak.goblin.probe=true [-Dstonebreak.goblin.probe.seed=12]  *     [-Dstonebreak.goblin.probe.spots="0,-400;250,-400"] [-Dstonebreak.goblin.probe.step=512 .areas=4]
 * </pre>
 * Without {@code spots} it surveys the first {@code areas} dry-land points of a {@code step}-block
 * grid round the origin. 2026-12-03 baseline (seed 12, spawn grassland 0,-400 and the desert at the
 * origin): 0-35% of points found a site before burrows, scouting and the natural-block fixes; ~100% after.
 */
class CampSiteProbeTest {

    private static final long TIMEOUT_NANOS = 240_000_000_000L;

    @Test
    void probe(@TempDir Path dir) throws Exception {
        assumeTrue(Boolean.getBoolean("stonebreak.goblin.probe"), "opt-in probe");
        assumeTrue(NativeTerrain.isAvailable(), "worldgen natives");
        long seed = Long.getLong("stonebreak.goblin.probe.seed", 12L);
        World world = World.createHeadless(new WorldConfiguration(4, 4), seed, TerrainGeneratorType.STANDARD,
                TerrainScalePreset.ONE_TO_FOUR, dir);
        try {
            String spots = System.getProperty("stonebreak.goblin.probe.spots", "");
            List<long[]> areas = new ArrayList<>();
            if (!spots.isEmpty()) {
                for (String s : spots.split(";")) {
                    String[] p = s.split(",");
                    areas.add(new long[] {Long.parseLong(p[0]), Long.parseLong(p[1])});
                }
            } else {
                areas.addAll(dryLands(world, 7, 9, Integer.getInteger("stonebreak.goblin.probe.areas", 4)));
            }
            for (long[] area : areas) {
                probeArea(world, area[0], area[1]);
            }
        } finally {
            world.cleanup();
        }
    }

    private static void probeArea(World world, long x, long z) throws Exception {
        int half = 112;
        world.setStreamCenters(List.of(new StreamCenter(x, world.topY(x, z), z, half, half,
                World.BAND_BELOW, World.BAND_ABOVE)));
        long deadline = System.nanoTime() + TIMEOUT_NANOS;
        int ring = 72;
        while (!(world.isColumnReadyAt(x, z) && world.isColumnReadyAt(x + ring, z + ring)
                && world.isColumnReadyAt(x - ring, z - ring) && world.isColumnReadyAt(x + ring, z - ring)
                && world.isColumnReadyAt(x - ring, z + ring))) {
            world.tickStream();
            if (System.nanoTime() > deadline) throw new AssertionError("load timeout");
            Thread.sleep(2);
        }
        for (int i = 0; i < 400; i++) {
            var st = world.streamStats();
            if (st.cubesGenerating() == 0 && st.populating() == 0 && st.installsPending() == 0 && st.planPending() == 0) break;
            world.tickStream();
            Thread.sleep(5);
        }
        CampTerrain terrain = CampTerrain.of(world);
        Goblin probe = new Goblin(null, new Vector3d(x, 80, z));
        CampWalker walker = CampWalker.of(world, NavProfiles.forEntity(probe));
        int tried = 0, found = 0, dug = 0, walkIn = 0;
        Map<String, Integer> why = new TreeMap<>();
        Map<String, Integer> builtBlocks = new TreeMap<>();
        Map<String, Integer> surface = new TreeMap<>();
        System.out.printf("=== area %d %d (top %d) ===%n", x, z, world.topY(x, z));
        for (int gx = -48; gx <= 48; gx += 16) {
            for (int gz = -48; gz <= 48; gz += 16) {
                int px = (int) (x + gx), pz = (int) (z + gz);
                int top = terrain.columnTop(px, pz);
                if (top == CampTerrain.NO_COLUMN) continue;
                BlockType ground = terrain.block(px, top, pz);
                if (ground == BlockType.WATER) continue;
                int fy = top;
                while (fy > top - 24 && !(terrain.standable(px, fy, pz)
                        && NaturalGround.isGroundRoof(terrain.block(px, fy - 1, pz)))) fy--;
                if (fy <= top - 24) continue;
                Vector3i feet = new Vector3i(px, fy, pz);
                tried++;
                BlockType floor = terrain.block(px, top - 1, pz);
                int soil = 0;
                while (soil < 12 && NaturalGround.isDiggable(terrain.block(px, top - 1 - soil, pz))) soil++;
                surface.merge(floor + "/soil" + soil, 1, Integer::sum);
                // A diagnostic re-run of the scan: count what each rule rejects.
                int standRoof = 0, small = 0, built = 0, cand = 0;
                List<Vector3i> cands = new ArrayList<>();
                for (int cx = px - CampSiteFinder.RADIUS; cx <= px + CampSiteFinder.RADIUS; cx++) {
                    for (int cz = pz - CampSiteFinder.RADIUS; cz <= pz + CampSiteFinder.RADIUS; cz++) {
                        int ct = terrain.columnTop(cx, cz);
                        if (ct == CampTerrain.NO_COLUMN) continue;
                        for (int y = ct - CampSiteFinder.MIN_DEPTH; y >= ct - CampSiteFinder.MAX_DEPTH; y--) {
                            if (!terrain.standable(cx, y, cz) || !terrain.roofed(cx, y, cz)) continue;
                            standRoof++;
                            int room = 0;
                            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++)
                                for (int dy = -1; dy <= 1; dy++) if (terrain.standable(cx + dx, y + dy, cz + dz)) { room++; break; }
                            if (room < CampSiteFinder.MIN_ROOM) { small++; continue; }
                            BlockType b = builtBlock(terrain, cx, y, cz);
                            if (b != null) { built++; builtBlocks.merge(String.valueOf(b), 1, Integer::sum); continue; }
                            cand++;
                            cands.add(new Vector3i(cx, y, cz));
                        }
                    }
                }
                var walkable = CampSiteFinder.walkableFrom(walker, feet, CampSiteFinder.RADIUS + 8);
                int candWalk = 0, candWalkSky = 0, outSky = 0, sampled = 0, oneWay = 0;
                StringBuilder sample = new StringBuilder();
                for (int ci = 0; ci < cands.size(); ci += Math.max(1, cands.size() / 12)) {
                    Vector3i c = cands.get(ci);
                    if (walkable.contains(c)) continue;
                    sampled++;
                    List<Vector3i> out = CampSiteFinder.pathToSky(walker, terrain, c);
                    if (out != null) {
                        outSky++;
                        Vector3i exit = out.get(out.size() - 1);
                        boolean nearWalk = false;
                        for (Vector3i e : out) if (walkable.contains(e)) { nearWalk = true; break; }
                        if (nearWalk) oneWay++;
                        if (sample.length() < 400) sample.append(String.format(" [%d,%d,%d d%d exit %d,%d,%d len%d%s]",
                                c.x, c.y, c.z, terrain.columnTop(c.x, c.z) - c.y, exit.x, exit.y, exit.z, out.size(), nearWalk ? " JOINS-WALK" : ""));
                    }
                }
                for (Vector3i c : cands) {
                    if (walkable.contains(c)) {
                        candWalk++;
                        if (candWalkSky < 3 && CampSiteFinder.reachesSky(walker, terrain, c)) candWalkSky++;
                    }
                }
                CampSiteFinder f = new CampSiteFinder(terrain, walker, feet, c -> true);
                while (!f.step(1_000_000)) { }
                CampSitePlan plan = f.result();
                String verdict;
                if (plan == null) {
                    verdict = walkable.isEmpty() ? "NO-WALK(start)" : cand == 0 ? "no-candidates" : candWalk == 0 ? "cands-not-walkable" : "cands-walkable-but-rejected";
                } else if (plan.needsDigging()) {
                    dug++; found++; verdict = "dig " + plan.dig().size();
                } else {
                    walkIn++; found++; verdict = "walk-in";
                }
                if (plan == null) why.merge(verdict, 1, Integer::sum);
                System.out.printf("  %5d %4d %5d %-14s walk=%5d standRoof=%4d small=%4d built=%4d cand=%4d candWalk=%4d sky>=%d -> %s%n",
                        px, top, pz, ground, walkable.size(), standRoof, small, built, cand, candWalk, candWalkSky,
                        verdict + (plan != null ? " " + plan.site().x + "," + plan.site().y + "," + plan.site().z : ""));
                if (sampled > 0) System.out.printf("        unwalkable sampled %d, walk out to sky %d, of those path crosses band walk %d%s%n", sampled, outSky, oneWay, sample);
            }
        }
        System.out.printf("SUMMARY area %d %d: tried %d, found %d (walk-in %d, dig %d); failures %s; built-by %s; surface %s%n",
                x, z, tried, found, walkIn, dug, why, builtBlocks, surface);
    }

    private static BlockType builtBlock(CampTerrain t, int x, int y, int z) {
        for (int dx = -CampSiteFinder.BUILT_REACH; dx <= CampSiteFinder.BUILT_REACH; dx++)
            for (int dz = -CampSiteFinder.BUILT_REACH; dz <= CampSiteFinder.BUILT_REACH; dz++)
                for (int dy = -1; dy <= CampSiteFinder.BUILT_HEADROOM; dy++) {
                    BlockType b = t.block(x + dx, y + dy, z + dz);
                    if (b != null && !NaturalGround.isNatural(b)) return b;
                }
        return null;
    }

    private static List<long[]> dryLands(World world, long x0, long z0, int want) {
        List<long[]> out = new ArrayList<>();
        for (int r = 0; r <= 24 && out.size() < want; r++) {
            for (int dx = -r; dx <= r && out.size() < want; dx++) {
                for (int dz = -r; dz <= r && out.size() < want; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    long step = Long.getLong("stonebreak.goblin.probe.step", 512L); long x = x0 + dx * step, z = z0 + dz * step;
                    if (isDry(world, x, z) && isDry(world, x + 48, z) && isDry(world, x - 48, z)
                            && isDry(world, x, z + 48) && isDry(world, x, z - 48)) {
                        out.add(new long[] {x, z});
                    }
                }
            }
        }
        return out;
    }

    private static boolean isDry(World world, long x, long z) {
        long top = world.topY(x, z);
        return top == world.surfaceY(x, z) && top > StandardTerrain.SEA_LEVEL + 4;
    }
}
