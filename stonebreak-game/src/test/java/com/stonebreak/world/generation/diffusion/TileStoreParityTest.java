package com.stonebreak.world.generation.diffusion;

import com.stonebreak.frozen.FrozenTileDiskCache;
import com.stonebreak.world.generation.diffusion.tgmpipe.FakeTerrain;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.TreeMap;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tiles on disk: the files of libstonebreak and of the Java before it are the same bytes, and each reads, keeps and drops what the other does. */
class TileStoreParityTest {

    private static final List<String> WORLDS = List.of("aaaa", "bbbb");

    private static FrozenTileDiskCache.Entry entry(long seed, int rows, int cols) {
        FakeTerrain.Made m = FakeTerrain.made(seed, 1, 2, rows, cols);
        return new FrozenTileDiskCache.Entry(m.rows(), m.cols(), m.planes(), m.surface());
    }

    private static void same(FrozenTileDiskCache.Entry a, FrozenTileDiskCache.Entry b, String at) {
        assertEquals(a == null, b == null, at);
        if (a == null) return;
        assertEquals(a.rows() + "x" + a.cols(), b.rows() + "x" + b.cols(), at);
        assertTrue(Arrays.deepEquals(a.planes(), b.planes()), at);
        assertEquals(List.copyOf(a.surface().keySet()), List.copyOf(b.surface().keySet()), at);
        a.surface().forEach((name, plane) -> assertArrayEquals(plane, b.surface().get(name), at));
    }

    private static Map<String, Long> files(Path root) throws IOException {
        Map<String, Long> out = new TreeMap<>();
        try (Stream<Path> all = Files.walk(root)) {
            for (Path p : all.toList()) out.put(root.relativize(p).toString(), Files.isDirectory(p) ? -1 : Files.size(p));
        }
        return out;
    }

    @Test
    void theFilesAreTheSameBytesAndEachReadsTheOthers(@TempDir Path dir) throws IOException {
        FrozenTileDiskCache old = new FrozenTileDiskCache(dir.resolve("old"), WORLDS, 1L << 30);
        try (NativeTileStore now = new NativeTileStore(dir.resolve("now"), WORLDS, 1L << 30)) {
            SplittableRandom r = new SplittableRandom(1);
            for (int i = 0; i < 80; i++) {
                int world = i % 2, x = r.nextInt(-5, 5), z = r.nextInt(), lod = 1 << r.nextInt(5);
                long seed = r.nextLong();
                FrozenTileDiskCache.Entry e = entry(i, 1 + r.nextInt(20), 1 + r.nextInt(20));
                old.put(world, seed, x, z, lod, e, Map.of());
                now.put(world, seed, x, z, lod, e);
                String name = WORLDS.get(world) + "/s" + seed + "_x" + x + "_z" + z + "_l" + lod + ".tile";
                assertArrayEquals(Files.readAllBytes(dir.resolve("old").resolve(name)), Files.readAllBytes(dir.resolve("now").resolve(name)), name);
                // The one's file in the other's folder.
                Files.copy(dir.resolve("old").resolve(name), dir.resolve("now").resolve(name), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                same(old.get(world, seed, x, z, lod, 7), now.get(world, seed, x, z, lod, 7), name);
                same(e, now.get(world, seed, x, z, lod, 7), name);
            }
            assertEquals(files(dir.resolve("old")), files(dir.resolve("now")), "and nothing is left lying about");
            assertEquals(old.statsJson(), now.stats());
        }
    }

    @Test
    void brokenFilesAreDroppedByBoth(@TempDir Path dir) throws IOException {
        FrozenTileDiskCache old = new FrozenTileDiskCache(dir.resolve("old"), WORLDS, 1L << 30);
        Path a = dir.resolve("old/aaaa/s1_x0_z0_l1.tile"), b = dir.resolve("now/aaaa/s1_x0_z0_l1.tile");
        int read = 0, dropped = 0;
        try (NativeTileStore now = new NativeTileStore(dir.resolve("now"), WORLDS, 1L << 30)) {
            SplittableRandom r = new SplittableRandom(2);
            for (int i = 0; i < 1500; i++) {
                byte[] bytes = FrozenTileDiskCache.encode(entry(i, 1 + r.nextInt(4), r.nextInt(5)), Map.of());
                for (int k = r.nextInt(4); k > 0; k--) {
                    switch (r.nextInt(4)) {
                        case 0 -> bytes = Arrays.copyOf(bytes, r.nextInt(bytes.length + 1));
                        case 1 -> bytes = Arrays.copyOf(bytes, bytes.length + r.nextInt(5));
                        case 2 -> { if (bytes.length > 0) bytes[r.nextInt(Math.min(bytes.length, 8))] = (byte) r.nextInt(8); }
                        default -> { if (bytes.length > 0) bytes[r.nextInt(bytes.length)] = (byte) r.nextInt(1, 4); }
                    }
                }
                Files.write(a, bytes);
                Files.write(b, bytes);
                FrozenTileDiskCache.Entry was = old.get(0, 1, 0, 0, 1, 7), is = now.get(0, 1, 0, 0, 1, 7);
                same(was, is, "file " + i);
                assertEquals(Files.exists(a), Files.exists(b), "file " + i);
                if (was == null) dropped++;
                else read++;
            }
            same(old.get(1, 1, 0, 0, 1, 7), now.get(1, 1, 0, 0, 1, 7), "none");
        }
        assertTrue(read > 300 && dropped > 300, read + " read, " + dropped + " dropped");
    }

    @Test
    void theSameFilesGoWhenThereAreTooMany(@TempDir Path dir) throws IOException {
        int goes = 0;
        for (int round = 0; round < 12; round++) {
            SplittableRandom r = new SplittableRandom(100 + round);
            Path o = dir.resolve("old" + round), n = dir.resolve("now" + round);
            // What an earlier game left: known only from the folder, with times of its own.
            for (int i = 0; i < 6; i++) {
                byte[] bytes = new byte[500 + r.nextInt(3000)];
                for (Path root : List.of(o, n)) {
                    Path p = root.resolve(i < 3 ? "aaaa" : "gone" + i).resolve("s9_x" + i + "_z0_l1.tile");
                    Files.createDirectories(p.getParent());
                    Files.write(p, bytes);
                    Files.setLastModifiedTime(p, FileTime.fromMillis(1_700_000_000_000L + 1000L * ((i * 7 + round) % 6)));
                }
            }
            long most = 20_000 + r.nextInt(20_000);
            FrozenTileDiskCache old = new FrozenTileDiskCache(o, WORLDS, most);
            try (NativeTileStore now = new NativeTileStore(n, WORLDS, most)) {
                for (int i = 0; i < 60; i++) {
                    int world = r.nextInt(2), x = r.nextInt(14), side = 8 + r.nextInt(8);
                    if (r.nextInt(3) == 0) {
                        same(old.get(world, 7, x, 0, 1, 7), now.get(world, 7, x, 0, 1, 7), "round " + round + " step " + i);
                    } else {
                        FrozenTileDiskCache.Entry e = entry(round * 1000L + i, side, side);
                        old.put(world, 7, x, 0, 1, e, Map.of());
                        now.put(world, 7, x, 0, 1, e);
                    }
                    Map<String, Long> was = files(o);
                    assertEquals(was, files(n), "round " + round + " step " + i);
                    assertEquals(old.statsJson(), now.stats(), "round " + round + " step " + i);
                    if (!was.containsKey("gone3")) goes++;
                }
            }
        }
        assertTrue(goes > 100, "folders of other worlds went " + goes);
    }
}
