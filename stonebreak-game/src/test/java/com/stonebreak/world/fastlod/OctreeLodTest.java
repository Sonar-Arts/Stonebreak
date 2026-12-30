package com.stonebreak.world.fastlod;

import com.openmason.engine.voxel.world.CubeLod;
import com.openmason.engine.voxel.world.LodMesh;
import com.openmason.engine.voxel.world.LodPolicy;
import com.openmason.engine.voxel.world.LodStats;
import com.openmason.engine.voxel.world.StreamCenter;
import com.stonebreak.world.World;
import com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset;
import com.stonebreak.world.generation.NativeTerrain;
import com.stonebreak.world.generation.TerrainGeneratorType;
import com.stonebreak.world.operations.WorldConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The far terrain's wiring over a real streamed world (headless): READY columns are never covered, everything else within
 * the radius is drawn once - explored land from its cubes, the rest from the generator - with records that stay inside their
 * nodes, another quality samples again, and releasing the shared cube store closes the LOD.
 */
class OctreeLodTest {

    private static final long SEED = 4242L;
    private static final long TIMEOUT_NANOS = 120_000_000_000L;

    private record Node(int level, long x, long y, long z) {
    }

    @Test
    void coversTheViewOnceAroundReadyDetail(@TempDir Path dir) throws Exception {
        assumeTrue(NativeTerrain.isAvailable(), "worldgen natives");
        assumeTrue(CubeLod.isAvailable(), "cv_lod");
        World world = World.createHeadless(new WorldConfiguration(4, 4), SEED, TerrainGeneratorType.STANDARD,
            TerrainScalePreset.ONE_TO_FOUR, dir.resolve("world"));
        OctreeLod lod = null;
        try {
            long x = 5, z = 3;
            long top = world.topY(x, z);
            world.setStreamCenters(List.of(new StreamCenter(x, top, z, 96, 64, World.BAND_BELOW, World.BAND_ABOVE)));
            long deadline = System.nanoTime() + TIMEOUT_NANOS;
            while (!(world.isColumnReadyAt(x, z) && world.isColumnReadyAt(x + 64, z) && world.isColumnReadyAt(x, z - 64))) {
                world.tickStream();
                assertTrue(System.nanoTime() < deadline, "stream READY timeout " + world.streamStats());
                Thread.sleep(2);
            }
            world.saveAll();

            lod = OctreeLod.create(world, world.cubeStore(), dir.resolve("lod"));
            assertNotNull(lod);
            Set<Node> drawn = new HashSet<>();
            int[] meshes = {0, 0};
            OctreeLod.NodeSink sink = new OctreeLod.NodeSink() {
                @Override
                public void show(int level, long nx, long ny, long nz, LodMesh mesh, boolean replace, boolean snap) {
                    drawn.add(new Node(level, nx, ny, nz));
                    assertEquals(1 << level, mesh.cellSize());
                    assertEquals(nx * (32L << level), mesh.originX());
                    if (mesh.quadCount() > 0) {
                        meshes[0]++;
                        checkRecords(mesh);
                    }
                    meshes[1] += mesh.waterCount();
                }

                @Override
                public void hide(int level, long nx, long ny, long nz) {
                    drawn.remove(new Node(level, nx, ny, nz));
                }
            };
            LodPolicy policy = OctreeLod.policy(48, 600, 64);
            settle(world, lod, x, top, z, policy, sink);
            assertTrue(meshes[0] > 0, "non-empty node meshes");
            LodStats before = lod.stats();
            assertEquals(0, before.fallbackFootprints(), "nothing is left undrawn");
            assertTrue(before.gridsSampledTotal() > 0, "unexplored land is sampled");
            assertEquals(0, before.gridsFailing());

            // Each column once: READY detail, or one drawn footprint.
            Set<List<Long>> feet = new HashSet<>();
            for (Node n : drawn) feet.add(List.of((long) n.level(), n.x(), n.z()));
            for (long cx = -600 >> 5; cx <= 600 >> 5; cx++) {
                for (long cz = -600 >> 5; cz <= 600 >> 5; cz++) {
                    if (Math.hypot(cx * 32 + 16 - x, cz * 32 + 16 - z) > 570) continue;
                    int covers = world.isColumnReady(cx, cz) ? 1 : 0;
                    for (long level = 0; level <= OctreeLod.MAX_LEVEL; level++) {
                        if (feet.contains(List.of(level, cx >> level, cz >> level))) covers++;
                    }
                    assertEquals(1, covers, "column " + cx + ", " + cz);
                }
            }

            world.getConfig().setLodQuality(FastLodQuality.ULTRA);
            settle(world, lod, x, top, z, policy, sink);
            assertTrue(lod.stats().gridsSampledTotal() > before.gridsSampledTotal(), "trees and caves reach further");

            OctreeLod.releaseStore(world.cubeStore());
            assertTrue(lod.isClosed(), "releasing the shared store closes the LOD");
        } finally {
            if (lod != null) {
                lod.close();
            }
            world.cleanup();
        }
    }

    private static void settle(World world, OctreeLod lod, long x, long y, long z, LodPolicy policy, OctreeLod.NodeSink sink)
        throws InterruptedException {
        long deadline = System.nanoTime() + TIMEOUT_NANOS;
        for (int quiet = 0; quiet < 20; ) {
            world.tickStream();
            lod.tick(x, y, z, policy, 0, sink);
            quiet = lod.isSettled() && lod.lastEventCount() == 0 ? quiet + 1 : 0;
            assertTrue(System.nanoTime() < deadline, "LOD idle timeout " + lod.stats());
            Thread.sleep(5);
        }
    }

    /** Cells stay inside the node; what is measured in blocks (trees, cave mouths) reaches out by a crown at most. */
    private static void checkRecords(LodMesh mesh) {
        ByteBuffer quads = mesh.quads().asByteBuffer().order(ByteOrder.nativeOrder());
        for (int q = 0; q < mesh.quadCount(); q++) {
            int w0 = quads.getInt(q * 16), w1 = quads.getInt(q * 16 + 4), face = w0 >>> 29;
            boolean blocks = (w1 & 1 << 30) != 0 && quads.getInt(q * 16 + 8) == -1;
            int at = quads.getInt(q * 16 + 12);
            int px = blocks ? (at & 0xFFFF) - 64 : (w0 & 511) - 8, pz = blocks ? (at >>> 16) - 64 : (w0 >>> 9 & 511) - 8;
            int w = w1 & 63, h = w1 >>> 6 & 2047, out = blocks ? 8 : 0, across = blocks ? 32 * mesh.cellSize() : 32;
            assertTrue(face <= 5 && w >= 1 && h >= 1, "face " + face + ", " + w + " x " + h);
            assertTrue(px >= -out && px + (face <= 3 ? w : 0) <= across + out, "x " + px);
            assertTrue(pz >= -out && pz + (face >= 4 ? w : face <= 1 ? h : 0) <= across + out, "z " + pz);
        }
    }
}
