package com.stonebreak.world.generation.diffusion.tgmpipe;

import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.frozen.FrozenTileDiskCache;
import com.stonebreak.world.generation.diffusion.NativeTileStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.stonebreak.world.generation.diffusion.tgmpipe.NativeModel.GAME;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The GPU-free pieces of the in-process terrain pipeline (native engine phase 3): the tile disk cache in the TGMPipe
 * service's file format (tile_cache.py SCHEMA 2), cache namespaces, surface-channel mapping, size parsing.
 */
class NativeTerrainPiecesTest {

    private static FrozenTileDiskCache.Entry entry(int rows, int cols) {
        short[][] planes = new short[7][rows * cols];
        for (int p = 0; p < 7; p++) {
            for (int k = 0; k < rows * cols; k++) {
                planes[p][k] = (short) (p * 1000 - k);
            }
        }
        Map<String, byte[]> surface = new LinkedHashMap<>();
        byte[] canopy = new byte[rows * cols];
        for (int k = 0; k < canopy.length; k++) {
            canopy[k] = (byte) (k % 256);
        }
        surface.put("canopy_cover", canopy);
        surface.put("not_a_channel_yet", new byte[rows * cols]);
        return new FrozenTileDiskCache.Entry(rows, cols, planes, surface);
    }

    private static String namespace(String world, String model, String export) {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> TerrainModelAbi.sbg_tile_namespace(s.of(world), s.of(model), s.of(export), out, cap));
        }
    }

    private static long parseBytes(String size) {
        System.setProperty("stonebreak.tgmpipe.diskCache", size);
        try {
            return TerrainModelAbi.sbg_model_setting(GAME.model, TerrainModelAbi.SBG_DISK_CACHE_BYTES);
        } finally {
            System.clearProperty("stonebreak.tgmpipe.diskCache");
        }
    }

    @Test
    void cacheFileRoundTripsInTheServiceFormat(@TempDir Path dir) throws IOException {
        NativeTileStore cache = new NativeTileStore(dir, List.of("nsA", "nsB"), 1L << 30);
        FrozenTileDiskCache.Entry e = entry(5, 3);
        cache.put(1, -42L, 7, -3, 2, e);
        Path file = dir.resolve("nsB").resolve("s-42_x7_z-3_l2.tile");
        assertTrue(Files.isRegularFile(file), "file named like tile_cache.py's _path");
        byte[] raw = Files.readAllBytes(file);
        // u32 rows, u32 cols (little endian), 7 int16 planes, u8 count, ...
        assertEquals(5, raw[0]);
        assertEquals(3, raw[4]);
        assertEquals(2, raw[8 + 2 * 7 * 15]);
        FrozenTileDiskCache.Entry back = cache.get(1, -42L, 7, -3, 2, 7);
        assertNotNull(back);
        assertEquals(5, back.rows());
        assertEquals(3, back.cols());
        for (int p = 0; p < 7; p++) {
            assertArrayEquals(e.planes()[p], back.planes()[p]);
        }
        assertEquals(List.of("canopy_cover", "not_a_channel_yet"), List.copyOf(back.surface().keySet()));
        assertArrayEquals(e.surface().get("canopy_cover"), back.surface().get("canopy_cover"));
        assertNull(cache.get(0, -42L, 7, -3, 2, 7), "worlds are separate namespaces");
    }

    @Test
    void tornFilesAreDroppedNotTrusted(@TempDir Path dir) throws IOException {
        NativeTileStore cache = new NativeTileStore(dir, List.of("ns"), 1L << 30);
        Path file = dir.resolve("ns").resolve("s1_x0_z0_l1.tile");
        Files.write(file, new byte[]{4, 0, 0, 0, 4, 0, 0, 0, 1, 2, 3});
        assertNull(cache.get(0, 1L, 0, 0, 1, 7));
        assertTrue(Files.notExists(file));
    }

    @Test
    void evictionKeepsTheRootUnderBudget(@TempDir Path dir) throws IOException {
        FrozenTileDiskCache.Entry e = entry(16, 16);
        long one = FrozenTileDiskCache.encode(e, Map.of()).length;
        NativeTileStore cache = new NativeTileStore(dir, List.of("ns"), one * 3);
        for (int i = 0; i < 6; i++) {
            cache.put(0, 1L, i, 0, 1, e);
        }
        long total;
        try (var s = Files.list(dir.resolve("ns"))) {
            total = s.mapToLong(p -> p.toFile().length()).sum();
        }
        assertTrue(total <= one * 3, "root holds " + total + " bytes, budget " + one * 3);
        assertNotNull(cache.get(0, 1L, 5, 0, 1, 7), "the newest tile survives");
    }

    @Test
    void namespacesSeparateWorldsModelsAndExports() {
        String a = namespace("{\"tile_size\":256}", "m:nt1", "k1");
        assertEquals(16, a.length());
        assertEquals(a, namespace("{\"tile_size\":256}", "m:nt1", "k1"));
        assertNotEquals(a, namespace("{\"tile_size\":128}", "m:nt1", "k1"));
        assertNotEquals(a, namespace("{\"tile_size\":256}", "m2:nt1", "k1"));
        assertNotEquals(a, namespace("{\"tile_size\":256}", "m:nt1", "k2"));
    }

    @Test
    void surfaceChannelsMapByName() {
        try (Scratch s = Scratch.open()) {
            assertEquals(0, TerrainModelAbi.sbg_surface_slot(s.of("canopy_cover")));
            assertEquals(9, TerrainModelAbi.sbg_surface_slot(s.of("scree")));
            assertEquals(GameAbi.SBG_NONE, TerrainModelAbi.sbg_surface_slot(s.of("mystery")));
        }
    }

    @Test
    void sizesParseLikeTheService() {
        assertEquals(8L << 30, parseBytes("8G"));
        assertEquals(512L << 20, parseBytes("512m"));
        assertEquals(1536L, parseBytes("1.5K"));
        assertEquals(1234L, parseBytes("1234"));
    }

    @Test
    void laneCountComesFromThePropertyWithinBounds() {
        String old = System.clearProperty("stonebreak.terrain.lanes");
        try {
            System.setProperty("stonebreak.terrain.lanes", "1");
            assertEquals(1, TerrainModelAbi.sbg_model_setting(GAME.model, TerrainModelAbi.SBG_LANES));     // the sequential pipeline (A/B, fallback)
            System.setProperty("stonebreak.terrain.lanes", "3");
            assertEquals(3, TerrainModelAbi.sbg_model_setting(GAME.model, TerrainModelAbi.SBG_LANES));
            System.setProperty("stonebreak.terrain.lanes", "0");
            assertEquals(1, TerrainModelAbi.sbg_model_setting(GAME.model, TerrainModelAbi.SBG_LANES));
            System.setProperty("stonebreak.terrain.lanes", "99");
            assertEquals(8, TerrainModelAbi.sbg_model_setting(GAME.model, TerrainModelAbi.SBG_LANES));
        } finally {
            if (old != null) {
                System.setProperty("stonebreak.terrain.lanes", old);
            } else {
                System.clearProperty("stonebreak.terrain.lanes");
            }
        }
    }

    @Test
    void autoLanesFollowTheGpuAndTheSystemMemory() {
        long bigRam = 128 * 1024;
        assertEquals(1, TerrainModelAbi.sbg_lanes_for(-1, bigRam));          // no nvidia-smi
        assertEquals(1, TerrainModelAbi.sbg_lanes_for(8192, bigRam));
        assertEquals(1, TerrainModelAbi.sbg_lanes_for(16384 - 1, bigRam));
        assertEquals(2,
                TerrainModelAbi.sbg_lanes_for(16384, bigRam));
        assertEquals(2, TerrainModelAbi.sbg_lanes_for(98304, bigRam));
        // A 5090 in a 32 GB machine (the 2026-11-20 report): one lane. A 48 GB machine reports ~47 GiB: two.
        assertEquals(1, TerrainModelAbi.sbg_lanes_for(32607, 31 * 1024));
        assertEquals(1, TerrainModelAbi.sbg_lanes_for(32607, -1));          // unknown RAM
        assertEquals(2, TerrainModelAbi.sbg_lanes_for(32607, 47 * 1024 + 512));
    }

    @Test
    void theHostCacheBudgetFollowsTheRam() {
        assertEquals(512L << 20, TerrainModelAbi.sbg_host_cache_for(-1));
        assertEquals(512L << 20, TerrainModelAbi.sbg_host_cache_for(16 * 1024));
        assertEquals(1024L << 20, TerrainModelAbi.sbg_host_cache_for(32 * 1024));
        assertEquals(2048L << 20, TerrainModelAbi.sbg_host_cache_for(64 * 1024));
        assertEquals(2048L << 20, TerrainModelAbi.sbg_host_cache_for(256 * 1024));
        String old = System.setProperty("stonebreak.terrain.hostCacheMb", "300");
        try {
            assertEquals(300L << 20, TerrainModelAbi.sbg_model_setting(GAME.model, TerrainModelAbi.SBG_HOST_CACHE_BYTES));
        } finally {
            if (old == null) System.clearProperty("stonebreak.terrain.hostCacheMb");
            else System.setProperty("stonebreak.terrain.hostCacheMb", old);
        }
    }
}
