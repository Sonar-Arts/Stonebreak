package com.stonebreak.world.save;

import com.stonebreak.frozen.FrozenCubeRegionFiles;
import com.stonebreak.frozen.FrozenCubeStoreCheck;
import com.stonebreak.frozen.FrozenFileSaveRepository;
import com.stonebreak.frozen.FrozenJsonPlayerSerializer;
import com.stonebreak.frozen.FrozenJsonWorldSerializer;
import com.stonebreak.frozen.FrozenPlayerSaveNames;
import com.stonebreak.frozen.FrozenWorldFormat;
import com.stonebreak.frozen.FrozenWorldLoading;
import com.stonebreak.frozen.FrozenWorldStorage;
import com.stonebreak.world.operations.WorldConfiguration;
import com.stonebreak.world.save.diagnostics.CubeStoreCheck;
import com.stonebreak.world.save.io.CubeRegionFiles;
import com.stonebreak.world.save.model.PlayerData;
import com.stonebreak.world.save.model.WorldData;
import com.stonebreak.world.save.repository.FileSaveRepository;
import com.stonebreak.world.save.repository.PlayerSaveNames;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import java.util.zip.CRC32C;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Folders of worlds by libstonebreak against the Java before it (#480): what opens, what is set aside, under which names, and what is left on the disk. */
class SavedFilesParityTest {

    private static final LocalDateTime TIME = LocalDateTime.of(2024, 3, 15, 10, 30, 45);

    @TempDir
    Path temp;

    private static void tree(Path root, SaveFuzz f) throws IOException {
        Files.createDirectories(root);
        byte[] good = new FrozenJsonWorldSerializer().serialize(WorldData.builder().seed(5).worldName("w").createdTime(TIME).lastPlayed(TIME).formatVersion(f.one(5) ? f.any(1, 3) : 2).bounds(f.one(8) ? 0 : -384, 640, f.one(9) ? 16 : 32).build());
        byte[] player = new FrozenJsonPlayerSerializer().serialize(PlayerData.builder().worldName("w").lastSaved(TIME).build());
        file(root.resolve("metadata.json"), good, f, 2);
        file(root.resolve("world.json"), good, f, 2);
        file(root.resolve("player.json"), player, f, 3);
        if (f.one(6)) Files.write(root.resolve("metadata.json.corrupt"), new byte[3]);
        if (f.one(8)) Files.write(root.resolve("metadata.json.corrupt.1"), new byte[4]);
        if (f.one(6)) Files.write(root.resolve("player.json.corrupt"), new byte[3]);
        if (f.one(5)) Files.createDirectories(root.resolve("cubes"));
        if (f.one(3) && Files.exists(root.resolve("cubes"))) Files.write(root.resolve("cubes/r.0.0.0.cvr"), new byte[1]);
        if (f.one(4)) Files.createDirectories(root.resolve("chunks/r.0.0"));
        if (f.one(2) && Files.exists(root.resolve("chunks"))) Files.write(root.resolve(f.any("chunks/r.0.0/c.0.0.sbc", "chunks/r.0.0/other", "chunks/c.sbc")), new byte[1]);
        if (f.one(7)) Files.createDirectories(root.resolve("players"));
    }

    /** One time in {@code missing} there is none; else it is fine, broken, empty, or a folder. */
    private static void file(Path at, byte[] good, SaveFuzz f, int missing) throws IOException {
        if (f.one(missing)) return;
        switch (f.below(8)) {
            case 0 -> Files.createDirectories(at);
            case 1 -> Files.write(at, new byte[0]);
            case 2, 3 -> Files.write(at, java.util.Arrays.copyOf(good, good.length / (2 + f.below(5))));
            default -> Files.write(at, good);
        }
    }

    private static Map<String, String> contents(Path root) throws IOException {
        Map<String, String> out = new TreeMap<>();
        try (Stream<Path> all = Files.walk(root)) {
            for (Path p : all.toList()) out.put(root.relativize(p).toString(), Files.isDirectory(p) ? "folder" : new String(Files.readAllBytes(p), StandardCharsets.ISO_8859_1));
        }
        return out;
    }

    /** What the system says about a file is in other words now. */
    private static String words(String message) {
        return message == null ? null : message.replaceAll("could not be read \\([^)]*\\)", "could not be read (why)").replaceAll("replace it \\((?!world.json is unreadable)[^)]*\\)", "replace it (why)");
    }

    @Test
    void worldsOpenTheSame() throws IOException {
        Map<String, Integer> seen = new TreeMap<>();
        for (int i = 0; i < SaveFuzz.rounds(200); i++) {
            Path a = temp.resolve("a" + i), b = temp.resolve("b" + i);
            tree(a, new SaveFuzz(i));
            tree(b, new SaveFuzz(i));
            FrozenWorldLoading.LoadResult was = new FrozenWorldLoading(a.toString()).loadWorld();
            SaveService.LoadResult is = new FileSaveRepository(b.toString()).load();
            String at = "folder " + i + ": " + contents(b).keySet();
            assertEquals(was.success(), is.isSuccess(), at);
            assertEquals(was.isIncompatible(), is.isIncompatible(), at);
            assertEquals(!was.success() && "World metadata not found".equals(was.error()), is.isWorldMissing(), at);
            assertEquals(words(was.error()), words(is.getError()), at);
            assertEquals(was.worldNotice(), is.getWorldNotice(), at);
            assertEquals(was.playerNotice(), is.getPlayerNotice(), at);
            assertEquals(SaveFuzz.all(was.worldData()), SaveFuzz.all(is.getWorldData()), at);
            assertEquals(SaveFuzz.all(was.playerData()), SaveFuzz.all(is.getPlayerData()), at);
            assertEquals(contents(a), contents(b), at);
            seen.merge((is.isSuccess() ? "opened" : is.isIncompatible() ? "incompatible" : is.isWorldMissing() ? "missing" : "refused") + (is.getWorldNotice() != null ? " rebuilt" : "")
                + (is.getPlayerNotice() != null ? " player aside" : ""), 1, Integer::sum);
        }
        assertEquals(java.util.Set.of("opened", "opened rebuilt", "opened player aside", "opened rebuilt player aside", "incompatible", "missing", "refused"), seen.keySet(), seen.toString());
    }

    @Test
    void recordsAreWrittenToTheSameFiles() throws IOException {
        WorldData world = WorldData.builder().seed(9).worldName("w").build();
        PlayerData player = PlayerData.createDefault("w");
        Path a = temp.resolve("a/deeper"), b = temp.resolve("b/deeper");
        FrozenFileSaveRepository was = new FrozenFileSaveRepository(a.toString());
        FileSaveRepository is = new FileSaveRepository(b.toString());
        was.saveWorld(world);
        was.savePlayer(player);
        is.saveWorld(world);
        is.savePlayer(player);
        for (String name : new String[]{"Bob", "a_b", "名前\uD83D", "", null}) {
            was.saveNamedPlayerBytes(name, new byte[]{1, 2, 0, 3});
            is.saveNamedPlayerBytes(name, new byte[]{1, 2, 0, 3});
        }
        assertEquals(contents(a), contents(b));
        // old names, and setting aside more than once
        for (Path root : new Path[]{a, b}) {
            Files.write(root.resolve("players/Old_Name.json"), new byte[]{7});
            Files.write(root.resolve("players/_anonymous.json"), new byte[]{8});
        }
        for (String name : new String[]{"Old Name", "old name", "  ", "Bob", "nobody"}) {
            assertArrayEquals(was.loadNamedPlayerBytes(name).orElse(null), is.loadNamedPlayerBytes(name).orElse(null), name);
        }
        for (int i = 0; i < 3; i++) {
            assertEquals(a.relativize(was.setNamedPlayerFileAside("Bob")), b.relativize(is.setNamedPlayerFileAside("Bob")));
            was.saveNamedPlayerBytes("Bob", new byte[]{9});
            is.saveNamedPlayerBytes("Bob", new byte[]{9});
        }
        assertEquals(contents(a), contents(b));
    }

    @Test
    void namesOfPlayersFilesAreTheSame() {
        SaveFuzz f = new SaveFuzz(480);
        for (int i = 0; i < SaveFuzz.rounds(5000); i++) {
            StringBuilder text = new StringBuilder();
            for (int n = f.any(0, 3, 8, 70); n > 0; n--) text.append(f.one(3) ? (char) f.below(65536) : f.one(4) ? " _.-\u2003\uD83D\uDE00".charAt(f.below(7)) : (char) ('0' + f.below(75)));
            String name = text.toString();
            assertEquals(FrozenPlayerSaveNames.stem(name), PlayerSaveNames.stem(name));
            assertEquals(FrozenPlayerSaveNames.legacyStem(name), PlayerSaveNames.legacyStem(name));
            assertEquals(name, PlayerSaveNames.nameOf(PlayerSaveNames.stem(name)));
        }
        for (String name : new String[]{null, "", " ", "\u2003\u001C", "\u00A0"}) {
            assertEquals(FrozenPlayerSaveNames.stem(name), PlayerSaveNames.stem(name));
            assertEquals(FrozenPlayerSaveNames.legacyStem(name), PlayerSaveNames.legacyStem(name));
        }
        // (Java also took "_.-123", which no name makes.)
        for (String bad : new String[]{"bob_", "_A", "_.12", "_.12g4", "_x_y__z", "_.0041", "a.b"}) {
            assertEquals(SaveFuzz.outcome(() -> FrozenPlayerSaveNames.decode(bad)).startsWith("FAILS"), SaveFuzz.outcome(() -> PlayerSaveNames.nameOf("@" + bad)).startsWith("FAILS"), bad);
        }
    }

    @Test
    void foldersAndFormatsAreTheSame() {
        String property = WorldStorage.DATA_DIR_PROPERTY, before = System.getProperty(property);
        try {
            for (String folder : new String[]{null, "", "  ", "/tmp/a b/é", "relative/../x", "/a//b/"}) {
                if (folder == null) System.clearProperty(property);
                else System.setProperty(property, folder);
                assertEquals(FrozenWorldStorage.worldsRoot(), WorldStorage.worldsRoot());
                assertEquals(FrozenWorldStorage.backupsRoot(), WorldStorage.backupsRoot());
                assertEquals(FrozenWorldStorage.menuShowcaseDir(), WorldStorage.menuShowcaseDir());
                assertEquals(FrozenWorldStorage.worldPath("My World"), WorldStorage.worldPath("My World"));
            }
        } finally {
            if (before == null) System.clearProperty(property);
            else System.setProperty(property, before);
        }
        for (int format : new int[]{Integer.MIN_VALUE, 0, 1, 2, 3}) {
            for (long low : new long[]{-384, 0, Long.MIN_VALUE}) {
                WorldData data = WorldData.builder().worldName("w").formatVersion(format).bounds(low, low == 0 ? 256 : 640, low == 0 ? 16 : 32).build();
                FrozenWorldFormat.Check was = FrozenWorldFormat.check(data);
                WorldFormat.Check is = WorldFormat.check(data);
                assertEquals(was.compatible(), is.compatible());
                assertEquals(was.reason(), is.reason());
            }
        }
        assertEquals(WorldConfiguration.CUBE_EDGE, com.stonebreak.abi.SavesAbi.SBG_SAVE_CUBE_EDGE);
        assertEquals(WorldConfiguration.MIN_Y, com.stonebreak.abi.GenerationAbi.SBG_MIN_Y);
        assertEquals(WorldConfiguration.MAX_Y, com.stonebreak.abi.GenerationAbi.SBG_MAX_Y);
        assertEquals(FrozenWorldFormat.CURRENT_VERSION, WorldFormat.CURRENT_VERSION);
    }

    /** Two headers as the engine's store writes them; {@code f} breaks some. */
    private static byte[] region(SaveFuzz f, boolean columns) {
        int sectors = columns ? 7 : 4, count = columns ? 1024 : 512;
        ByteBuffer file = ByteBuffer.allocate((2 * sectors + 1) * 4096).order(ByteOrder.LITTLE_ENDIAN);
        long[] place = {f.any(0L, -1L, f.large()), f.any(0L, -12L), f.any(3L, f.large())};
        for (int slot = 0; slot < 2; slot++) {
            int at = slot * sectors * 4096;
            file.putInt(at, f.one(20) ? 7 : 0x47525643).putShort(at + 4, (short) (f.one(20) ? 2 : 1)).putShort(at + 6, (short) (f.one(20) ? 3 : columns ? 2 : 1)).putInt(at + 8, f.one(9) ? 16 : 32)
                .putInt(at + 12, columns ? 32 : 8).putInt(at + 16, f.one(20) ? f.any(0, -1, 5000) : count).putInt(at + 20, f.one(20) ? f.any(0, 65, 1) : sectors).putLong(at + 24, f.below(4));
            for (int i = 0; i < 3; i++) file.putLong(at + 32 + 8 * i, place[i]);
            for (int i = 0; i < count; i++) file.putInt(at + 64 + i * 24 + 8, f.one(9) ? -1 : f.below(5000)).putInt(at + 64 + i * 24 + 12, f.below(90000)).putInt(at + 64 + i * 24 + 20, f.one(3) ? 1 : 2);
            CRC32C crc = new CRC32C();
            crc.update(file.array(), at, 64 + count * 24);
            file.putInt(at + 64 + count * 24, f.one(6) ? 1 : (int) crc.getValue());
        }
        return f.one(6) ? java.util.Arrays.copyOf(file.array(), f.below(file.capacity())) : file.array();
    }

    @Test
    void headersOfRegionsReadTheSame() throws IOException {
        SaveFuzz f = new SaveFuzz(480);
        int read = 0, failed = 0;
        for (int i = 0; i < 60; i++) {
            Path world = temp.resolve("w" + i), cubes = Files.createDirectories(world.resolve("cubes"));
            for (int k = 0; k < 5; k++) Files.write(cubes.resolve(f.one(3) ? "c." + k + ".0.cvc" : "r." + k + ".0.0.cvr"), region(f, f.one(3)));
            Files.write(cubes.resolve("other.txt"), new byte[3]);
            if (!f.one(3)) Files.write(cubes.resolve("block_states.txt"), f.any("a\nb\n", "a\r\n\r\nb", "", "\n\n", "é\r").getBytes(StandardCharsets.UTF_8));
            assertEquals(FrozenCubeRegionFiles.regionFiles(cubes), CubeRegionFiles.regionFiles(cubes));
            assertEquals(FrozenCubeRegionFiles.countCubes(cubes), CubeRegionFiles.countCubes(cubes));
            assertEquals(FrozenCubeStoreCheck.check(world).toString(), CubeStoreCheck.check(world, null, false).toString());
            assertEquals(FrozenCubeStoreCheck.check(world).problems(), CubeStoreCheck.check(world, null, false).problems());
            for (Path file : CubeRegionFiles.regionFiles(cubes)) {
                FrozenCubeRegionFiles.Header was;
                try {
                    was = FrozenCubeRegionFiles.read(file);
                } catch (IOException e) {
                    failed++;
                    assertEquals("FAILS " + e.getMessage(), SaveFuzz.outcome(() -> CubeRegionFiles.read(file)));
                    continue;
                }
                read++;
                CubeRegionFiles.Header is = CubeRegionFiles.read(file);
                assertEquals(was.kind() + " " + was.cubeEdge() + " " + was.regionEdge() + " " + was.generation() + " " + was.rx() + " " + was.ry() + " " + was.rz() + " " + was.recordCount() + " " + was.storedBytes()
                    + " " + was.rawBytes(), is.kind() + " " + is.cubeEdge() + " " + is.regionEdge() + " " + is.generation() + " " + is.rx() + " " + is.ry() + " " + is.rz() + " " + is.recordCount() + " "
                    + is.storedBytes() + " " + is.rawBytes());
                if (was.kind() == FrozenCubeRegionFiles.KIND_CUBE) assertArrayEquals(was.cubeKeys(), is.cubeKeys());
            }
        }
        assertTrue(read > 150 && failed > 20, "read " + read + ", failed " + failed);
        Path none = temp.resolve("none");
        assertEquals(FrozenCubeRegionFiles.regionFiles(none), CubeRegionFiles.regionFiles(none));
        assertEquals(0, CubeRegionFiles.countCubes(none));
        assertEquals(FrozenCubeStoreCheck.check(none).toString(), CubeStoreCheck.check(none, null, false).toString());
    }
}
