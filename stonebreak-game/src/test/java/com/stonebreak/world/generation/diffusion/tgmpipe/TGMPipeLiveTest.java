package com.stonebreak.world.generation.diffusion.tgmpipe;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.world.generation.ClimateLayout;
import com.stonebreak.world.generation.HeightCurveVersion;
import com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset;
import com.stonebreak.world.generation.diffusion.DiffusionTileCache;
import com.stonebreak.world.generation.diffusion.TGMPipeException;
import com.stonebreak.world.generation.diffusion.TileRequestCancelledException;
import com.stonebreak.world.generation.diffusion.heightmap.HeightMapGenerator;
import com.stonebreak.world.operations.WorldConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The real terrain pipeline, driven the way the game drives it: the native engine in-process on the model's release
 * export. Opt-in ({@code -Dstonebreak.tgmpipe.live=true}): it needs the packaged model (Git LFS), the native terrain
 * library, the CUDA compiler (downloaded on first use) and a CUDA device, and takes about a minute.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@RequiresDaedalus
class TGMPipeLiveTest {

    private static final int OVERVIEW_LOD = 8;
    private static TGMPipe service;

    @BeforeAll
    static void start() {
        assumeTrue(Boolean.getBoolean("stonebreak.tgmpipe.live"), "live TGMPipe test is opt-in");
        service = TGMPipe.getInstance();
        List<Double> progress = new ArrayList<>();
        service.ensureRunning(progress::add);
        assertEquals(List.of(0.0, 1.0), progress);
        service.ensureRunning(fraction -> { throw new AssertionError("already running: no restart"); });
    }

    @AfterAll
    static void stop() {
        if (service != null) service.shutdown();
    }

    private static DiffusionTileCache tiles(long seed, int lod, TerrainScalePreset scale) {
        return new DiffusionTileCache(seed, lod, TGMPipe.PRIORITY_PREVIEW, scale, ClimateLayout.DEFAULT);
    }

    private static String namespace(TerrainScalePreset scale) {
        return service.cacheNamespace(scale, ClimateLayout.DEFAULT, HeightCurveVersion.CURRENT);
    }

    /** The land's heights of the tile at the origin, row after row along x. */
    private static int[] heights(DiffusionTileCache tiles) throws Exception {
        CompletableFuture.supplyAsync(() -> tiles.getTile(0, 0)).get(4, TimeUnit.MINUTES);
        int n = TerrainModelAbi.SBG_TILE_SIZE;
        HeightMapGenerator heights = new HeightMapGenerator(tiles);
        int[] out = new int[n * n];
        for (int i = 0; i < out.length; i++) out[i] = heights.generateHeight(i / n, i % n);
        return out;
    }

    private static long freshSeed() {
        return ThreadLocalRandom.current().nextLong(); // never in the disk cache
    }

    @Test
    @Order(1)
    void oneServiceServesAnySeed() throws Exception {
        long a = freshSeed();
        long b = freshSeed();
        try (var first = tiles(a, OVERVIEW_LOD, TerrainScalePreset.ONE_TO_FOUR);
             var second = tiles(b, OVERVIEW_LOD, TerrainScalePreset.ONE_TO_FOUR)) {
            int[] ta = heights(first), tb = heights(second);
            for (int h : ta) assertTrue(h > 0 && h < WorldConfiguration.MAX_Y, "height " + h);
            assertFalse(Arrays.equals(ta, tb), "two seeds, two worlds");
        }
        String status = NativeModel.GAME.status();
        assertTrue(status.contains("\"backend\":\"native\""), status);
        // The far terrain's kept grids are keyed on it: without it every world's LOD cache is thrown away.
        String namespace = namespace(TerrainScalePreset.ONE_TO_FOUR);
        assertTrue(namespace != null && namespace.matches("[0-9a-f]{16}"), "cache namespace: " + namespace);
    }

    @Test
    @Order(1)
    void oneServiceBuildsBothScalesIntoSeparateCaches() throws Exception {
        long seed = freshSeed();
        try (var quarter = tiles(seed, 1, TerrainScalePreset.ONE_TO_FOUR);
             var half = tiles(seed, 1, TerrainScalePreset.ONE_TO_TWO)) {
            int[] q = heights(quarter), h = heights(half);
            assertNotEquals(null, namespace(TerrainScalePreset.ONE_TO_TWO));
            assertNotEquals(namespace(TerrainScalePreset.ONE_TO_FOUR),
                    namespace(TerrainScalePreset.ONE_TO_TWO), "each scale caches apart");
            // The 1:2 tile is the 1:4 tile's top-left quarter at twice the resolution: different blocks.
            assertFalse(Arrays.equals(q, h), "a 1:2 tile must not be the 1:4 tile");
        }
    }

    @Test
    @Order(1)
    void oneToOneTilesBuildFromTheSameService() throws Exception {
        // 1:1 (15 m blocks): the handshake's fractional downscale (0.5) reaches the service, which draws two blocks
        // per model pixel (SR-15 when the model folder has sr15.pt, else its bilinear stand-in).
        long seed = freshSeed();
        try (var one = tiles(seed, 1, TerrainScalePreset.ONE_TO_ONE)) {
            int[] t = heights(one);
            assertNotEquals(null, namespace(TerrainScalePreset.ONE_TO_ONE));
            assertNotEquals(namespace(TerrainScalePreset.ONE_TO_TWO),
                    namespace(TerrainScalePreset.ONE_TO_ONE), "each scale caches apart");
            int lo = Arrays.stream(t).min().orElseThrow(), hi = Arrays.stream(t).max().orElseThrow();
            assertTrue(lo > 0 && hi < WorldConfiguration.MAX_Y && hi > lo, lo + ".." + hi);
        }
    }

    @Test
    @Order(2)
    void aClosedCacheWithdrawsItsTiles() throws Exception {
        var cache = tiles(freshSeed(), 1, TerrainScalePreset.ONE_TO_FOUR);
        CompletableFuture<?> pending = CompletableFuture.supplyAsync(() -> cache.getTile(0, 0));
        Thread.sleep(200);   // it waits by now
        cache.close();
        ExecutionException e = assertThrows(ExecutionException.class, () -> pending.get(10, TimeUnit.SECONDS));
        assertInstanceOf(TileRequestCancelledException.class, e.getCause());
    }

    @Test
    @Order(4)
    void aStoppedPipelineFailsFast() throws Exception {
        service.shutdown();
        var cache = tiles(freshSeed(), OVERVIEW_LOD, TerrainScalePreset.ONE_TO_FOUR);
        assertThrows(TGMPipeException.class, () -> cache.getTile(0, 0));
    }
}
