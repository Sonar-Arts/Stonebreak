package com.stonebreak.rendering.gameWorld;

import com.openmason.engine.rendering.RenderOrigin;
import com.openmason.engine.voxel.terrain.MasonTerrain;
import com.openmason.engine.voxel.terrain.TerrainCubes;
import com.openmason.engine.voxel.world.CendaVoxelWorld;
import com.openmason.engine.voxel.world.CubeWorld;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The terrain pass's view over Stonebreak's world bounds, without GL: cubes the walk finds missing are capped for the
 * stand-ins (the total still counts them all), a warm view allocates nothing, far coordinates see what near ones do, and
 * a camera outside the world draws by its frustum alone. Plus the F3 Hi-Z row's wording.
 */
class NearTerrainViewTest {

    private static final int SURFACE_Y = 64;

    private static TerrainCubes cubes(MasonTerrain terrain, int maxProxies) {
        return terrain.createCubes(new TerrainCubes.Settings(WorldConfiguration.MIN_CUBE_Y, WorldConfiguration.MAX_CUBE_Y, 5f,
                0.25f, true, true, true, maxProxies));
    }

    @AfterEach
    void resetOrigin() {
        RenderOrigin.reset();
    }

    @Test
    void walkCapsMissingCubesAndAllocatesNothingWhenWarm() {
        assumeTrue(CendaVoxelWorld.isAvailable(), "needs the Cenda voxel library");
        // Every column's surface at y=64: cubes cy >= 2 are known air, cy <= 1 unknown (terminal "missing").
        try (CubeWorld voxels = CubeWorld.create(WorldConfiguration.MIN_Y, WorldConfiguration.MAX_Y, 0,
                (cx, cz, sky, top) -> {
                    Arrays.fill(sky, SURFACE_Y);
                    Arrays.fill(top, SURFACE_Y);
                    return true;
                })) {
            for (int cx = -1; cx <= 1; cx++) {
                for (int cz = -1; cz <= 1; cz++) {
                    voxels.createCube(cx, 3, cz, 0); // present air around the camera cube (0, 3, 0)
                }
            }
            double camX = 16.5, camY = 110.5, camZ = 16.5;
            RenderOrigin.update(camX, camY, camZ);
            float ex = (float) (camX - RenderOrigin.blockX());
            float ey = (float) (camY - RenderOrigin.blockY());
            float ez = (float) (camZ - RenderOrigin.blockZ());
            Matrix4f viewProj = new Matrix4f().perspective((float) Math.toRadians(90), 16f / 9f, 0.1f, 2000f)
                    .lookAt(ex, ey, ez, ex + 1f, ey - 0.6f, ez + 0.3f, 0f, 1f, 0f);

            MasonTerrain terrain = MasonTerrain.create();
            TerrainCubes cubes = cubes(terrain, 16);
            TerrainCubes.Visible seen = cubes.view(voxels, viewProj, camX, camY, camZ, 256);

            assertTrue(seen.walked(), "the native walk ran");
            assertTrue(seen.missingTotal() > 16, "walk reaches the unknown layer: " + seen.missingTotal());
            assertEquals(16, seen.missing(), "stand-ins see at most the cap");

            // Warm up (JIT + buffer growth), then the best window of frames must allocate nothing beyond what the
            // engine's bare native walk allocates in this JVM. In a fresh JVM that is nothing; deep into the full
            // suite the JDK's shared downcall adapters no longer scalar-replace their temporaries, so the bare call
            // itself allocates (~144 B, measured 2026-12-19).
            float[] planes = new float[24];
            for (int p = 0; p < 6; p++) planes[p * 4 + 3] = 1f;
            com.openmason.engine.voxel.world.VisibleCubeBuffers raw =
                    new com.openmason.engine.voxel.world.VisibleCubeBuffers();
            int radius = seen.walkRadius();
            for (int f = 0; f < 300; f++) {
                cubes.view(voxels, viewProj, camX, camY, camZ, 256);
                voxels.visibleCubes(0, 3, 0, radius, planes, raw);
            }
            long m0 = allocated();
            long meterCost = allocated() - m0;
            long best = Long.MAX_VALUE;
            long bareBest = Long.MAX_VALUE;
            for (int w = 0; w < 5; w++) {
                long before = allocated();
                for (int f = 0; f < 50; f++) {
                    cubes.view(voxels, viewProj, camX, camY, camZ, 256);
                }
                best = Math.min(best, Math.max(0L, allocated() - before - meterCost));
                before = allocated();
                for (int f = 0; f < 50; f++) {
                    voxels.visibleCubes(0, 3, 0, radius, planes, raw);
                }
                bareBest = Math.min(bareBest, Math.max(0L, allocated() - before - meterCost));
            }
            assertTrue(best <= bareBest, "bytes allocated by the best window of 50 warm views: " + best
                    + ", by 50 bare native walks: " + bareBest);
            cubes.close();
            terrain.close();
        }
    }

    /** The walk's frustum is measured from the camera cube: millions of blocks out it must cut the same cubes. */
    @Test
    void farFromZeroTheViewIsTheSame() {
        assumeTrue(CendaVoxelWorld.isAvailable(), "needs the Cenda voxel library");
        long[] totals = new long[2];
        try (MasonTerrain terrain = MasonTerrain.create(); TerrainCubes cubes = cubes(terrain, 64)) {
            long[] offsets = {0, 1L << 40};
            for (int i = 0; i < 2; i++) {
                long at = offsets[i];
                try (CubeWorld voxels = CubeWorld.create(WorldConfiguration.MIN_Y, WorldConfiguration.MAX_Y, 0,
                        (cx, cz, sky, top) -> {
                            Arrays.fill(sky, SURFACE_Y);
                            Arrays.fill(top, SURFACE_Y);
                            return true;
                        })) {
                    double camX = at + 16.5, camY = 110.5, camZ = -at + 16.5;
                    RenderOrigin.update(camX, camY, camZ);
                    float ex = (float) (camX - RenderOrigin.blockX());
                    float ey = (float) (camY - RenderOrigin.blockY());
                    float ez = (float) (camZ - RenderOrigin.blockZ());
                    Matrix4f viewProj = new Matrix4f().perspective((float) Math.toRadians(60), 16f / 9f, 0.1f, 2000f)
                            .lookAt(ex, ey, ez, ex + 1f, ey - 0.6f, ez + 0.3f, 0f, 1f, 0f);
                    TerrainCubes.Visible seen = cubes.view(voxels, viewProj, camX, camY, camZ, 256);
                    assertTrue(seen.walked());
                    totals[i] = seen.missingTotal();
                }
            }
        }
        assertTrue(totals[0] > 20, "cubes in view: " + totals[0]);
        assertEquals(totals[0], totals[1]);
    }

    /**
     * A camera flown above the world's top (y 850 > MAX_Y 640): the walk used to start in the out-of-bounds
     * camera cube, whose every neighbour the native walk skips, so nothing below was reached (a sky hole over
     * READY terrain). It now starts from the top in-bounds cube of the camera's column and reaches the surface,
     * looking straight down AND obliquely (where the start column itself is out of the frustum).
     */
    @Test
    void cameraOutsideTheBoundsDrawsByFrustumOnly() {
        assumeTrue(CendaVoxelWorld.isAvailable(), "needs the Cenda voxel library");
        // A REMOTE-like world: no surface callback, so every column without a record is UNKNOWN. From above
        // the world a walk started in such a column meets only unknown (terminal) cubes and reached nothing,
        // so every READY column still loaded (the LOD hidden there) disappeared at once. Above / below the
        // bounds there is nothing to occlude: no walk, every drawable cube in the frustum draws.
        try (CubeWorld voxels = CubeWorld.create(WorldConfiguration.MIN_Y, WorldConfiguration.MAX_Y, 0, null)) {
            MasonTerrain terrain = MasonTerrain.create();
            TerrainCubes cubes = cubes(terrain, 64);
            for (double camY : new double[] {850.5, 1000.5, WorldConfiguration.MIN_Y - 40.5}) {
                double camX = 16.5, camZ = 16.5;
                RenderOrigin.update(camX, camY, camZ);
                float ex = (float) (camX - RenderOrigin.blockX());
                float ey = (float) (camY - RenderOrigin.blockY());
                float ez = (float) (camZ - RenderOrigin.blockZ());
                Matrix4f viewProj = new Matrix4f().perspective((float) Math.toRadians(70), 16f / 9f, 0.1f, 4000f)
                        .lookAt(ex, ey, ez, ex, ey - 1f, ez + 0.001f, 0f, 1f, 0f);
                TerrainCubes.Visible seen = cubes.view(voxels, viewProj, camX, camY, camZ, 640);
                assertFalse(seen.walked(), "no walk from y " + camY);
                assertEquals(0, seen.missingTotal(), "no stand-ins outside the bounds");
            }
            // Inside the bounds the walk still runs (and walks through an unknown camera cube).
            RenderOrigin.update(16.5, 600.5, 16.5);
            assertTrue(cubes.view(voxels, new Matrix4f().perspective((float) Math.toRadians(70), 16f / 9f, 0.1f, 4000f),
                16.5, 600.5, 16.5, 128).walked(), "walk inside the bounds");
            cubes.close();
            terrain.close();
        }
    }

    private static TerrainCubes.Stats stats(int gpuCull, boolean occlusion, boolean multisampled, long gpuFrame) {
        return new TerrainCubes.Stats(0, 0, 0, new long[4], new int[4], new int[4], 0, gpuCull, 0, 0, 0, 0, 0, 0, occlusion,
            multisampled, 7, 2, gpuFrame, 80, 120, 30, 10);
    }

    @Test
    void hizRowNamesEveryState() {
        assertTrue(TerrainRenderStats.hizRow(stats(0, false, false, -1)).startsWith("off (CPU"));
        assertTrue(TerrainRenderStats.hizRow(stats(1, false, false, -1)).contains("stonebreak.hiz=off"));
        assertTrue(TerrainRenderStats.hizRow(stats(1, true, true, -1)).contains("multisampled"));
        assertEquals("on, 7/2 cmds early/late, no GPU counters yet", TerrainRenderStats.hizRow(stats(1, true, false, -1)));
        assertEquals("30/120 occluded, 80+10 drawn", TerrainRenderStats.hizRow(stats(1, true, false, 9)));
    }

    private static long allocated() {
        return ((com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean())
                .getThreadAllocatedBytes(Thread.currentThread().threadId());
    }
}
