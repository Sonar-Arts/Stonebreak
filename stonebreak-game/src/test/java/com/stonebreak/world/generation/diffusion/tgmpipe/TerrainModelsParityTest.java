package com.stonebreak.world.generation.diffusion.tgmpipe;

import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.abi.TerrainModelAbi.sbg_machine;
import com.openmason.engine.cenda.NativeApi;
import com.stonebreak.frozen.FrozenDaedalusRequirements;
import com.stonebreak.frozen.FrozenNvrtcTool;
import com.stonebreak.frozen.FrozenTerrainModels;
import com.stonebreak.frozen.FrozenTerrainPipe;
import com.stonebreak.frozen.FrozenTerrainVram;
import com.stonebreak.frozen.FrozenTileLauncher;
import com.stonebreak.frozen.FrozenTileService;
import com.stonebreak.world.generation.TerrainModelRef;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Which model a world runs, what is said about it, the machine it needs and the compiler it is given: libstonebreak against the Java before it. */
class TerrainModelsParityTest {

    private static final String[] PROPERTIES = {"stonebreak.tgmpipe.repoDir", "stonebreak.tgmpipe.model", "stonebreak.tgmpipe.forceModel",
        "stonebreak.terrain.lanes", "stonebreak.terrain.hostCacheMb", "stonebreak.tgmpipe.pinnedMb", "stonebreak.terrain.poolHostKeepMb",
        "stonebreak.tgmpipe.diskCache", "stonebreak.terrain.nativeDir"};

    @AfterEach
    void clear() {
        for (String p : PROPERTIES) System.clearProperty(p);
    }

    private static void set(String property, String value) {
        if (value == null) System.clearProperty(property);
        else System.setProperty(property, value);
    }

    /** What the call gives, or how it fails. */
    private static String said(java.util.function.Supplier<?> call) {
        try {
            return String.valueOf(call.get());
        } catch (RuntimeException e) {
            return "! " + e.getMessage();
        }
    }

    @Test
    void theModelOfEveryWorld(@TempDir Path dir) throws IOException {
        FakeMachine machine = new FakeMachine();
        machine.install();
        String pointer = "version https://git-lfs.github.com/spec/v1\noid sha256:00\nsize 1\n";
        int[] seen = new int[5];
        new FrozenTerrainPipe();   // FrozenTerrainPipe.modelPath() asks the one that is there
        try (NativeModel now = new NativeModel(machine)) {
            for (int round = 0; round < 60; round++) {
                SplittableRandom r = new SplittableRandom(round);
                Path slm = dir.resolve("slm" + round);
                String[] folders = {"checkpoints/exp2-r3", "checkpoints/exp2-old", "checkpoints/exp2/world_exp2b", "checkpoints/v4", "checkpoints/renamed", "checkpoints/a/b"};
                String[] ids = {"aaa111", "bbb222", " ccc333 ", "0123456789abcdef", ""};
                for (String f : folders) {
                    if (r.nextInt(3) == 0) continue;
                    Path folder = slm.resolve(f), export = folder.resolve("native");
                    Files.createDirectories(export);
                    if (r.nextInt(6) != 0) Files.writeString(export.resolve("manifest.json"), "{}");
                    if (r.nextInt(5) == 0) Files.writeString(export.resolve("relief.cim"), pointer);
                    if (r.nextInt(5) == 0) Files.writeString(export.resolve("detail.cim"), pointer);
                    switch (r.nextInt(7)) {
                        case 0 -> Files.writeString(folder.resolve("release.json"), "{\"schema\":1}");
                        case 1 -> Files.writeString(folder.resolve("release.json"), "{\"content_id\":12}");
                        case 2 -> Files.writeString(folder.resolve("release.json"), "{\"content_id\":null}");
                        case 3 -> Files.writeString(folder.resolve("release.json"), "no json");
                        case 4 -> { }
                        default -> Files.writeString(folder.resolve("release.json"), "{\"content_id\":\"" + ids[r.nextInt(ids.length)] + "\"}");
                    }
                }
                set("stonebreak.tgmpipe.repoDir", r.nextInt(5) == 0 ? slm + "//" : slm.toString());
                String[] models = {null, null, " ", folders[r.nextInt(6)], slm.resolve(folders[r.nextInt(6)]).toString(), dir.resolve("elsewhere").toString()};
                set("stonebreak.tgmpipe.model", models[r.nextInt(models.length)]);
                set("stonebreak.tgmpipe.forceModel", r.nextInt(3) == 0 ? "TRUE" : null);
                String at = "round " + round;
                TerrainModelRef current = FrozenTerrainModels.current();
                assertEquals(current.path() + " | " + current.contentId(), now.ref(null), at);
                assertEquals(FrozenTileLauncher.nativeDir().toString(), now.place(TerrainModelAbi.SBG_MODEL_EXPORT), at);
                assertEquals(FrozenTerrainPipe.modelPath(), now.place(TerrainModelAbi.SBG_MODEL_PATH), at);
                assertEquals(FrozenTerrainPipe.generatorLabel(), now.place(TerrainModelAbi.SBG_MODEL_LABEL), at);
                List<String> paths = new ArrayList<>(List.of(folders));
                paths.addAll(List.of("checkpoints/v3/", "checkpoints\\v2", "checkpoints/none", slm.resolve("checkpoints/exp2-old") + "/", dir.toString(), "checkpoints/../checkpoints/exp2-old"));
                for (String path : paths) {
                    assertEquals(FrozenTerrainModels.installProblem(path), now.problem(path), at + " " + path);
                    TerrainModelRef ref = FrozenTerrainModels.refOf(path);
                    assertEquals(ref.path() + " | " + ref.contentId(), now.ref(path).replace('\\', '/'), at + " " + path);
                    for (String id : ids) {
                        TerrainModelRef world = new TerrainModelRef(path, id);
                        FrozenTerrainModels.Choice c = FrozenTerrainModels.resolve(world);
                        assertEquals(c.path() + " | " + c.matches() + " | " + c.notice(), now.choose(path, id, false), at + " " + world);
                        String notice = String.valueOf(c.notice());
                        seen[notice.contains("forced") ? 0 : notice.contains("retired") ? 1 : notice.contains("not installed") ? 2 : c.path().equals(world.path()) ? 3 : 4]++;
                    }
                }
                if (round % 10 == 0) {
                    assertEquals(FrozenTerrainModels.resolve(null).notice(), now.choose(TerrainModelRef.LEGACY.path(), "", false).split(" \\| ", 3)[2]);
                }
            }
        }
        for (int i = 0; i < seen.length; i++) assertTrue(seen[i] > 20, "way " + i + " of choosing: " + seen[i]);
    }

    @Test
    void whatTheMachineHasToHave() {
        SplittableRandom r = new SplittableRandom(3);
        int enough = 0;
        String[] lines = {"NVIDIA GeForce RTX 4070, 12282", "NVIDIA RTX A2000, 6138", "Card, with a comma, 4096", "RTX 3050 Ti, 4097", "NVIDIA-SMI has failed", ", 12", "x,",
            "y, 12 MiB", "  spaced \t,  24564  ", "N/A, [N/A]"};
        for (int i = 0; i < 4000; i++) {
            List<String> smi = new ArrayList<>();
            for (int n = r.nextInt(4); n > 0; n--) smi.add(lines[r.nextInt(lines.length)]);
            long ram = r.nextInt(5) == 0 ? -1 : r.nextLong(40_000);
            int cpus = r.nextInt(1, 20);
            String[] gpu = FrozenDaedalusRequirements.pickGpu(smi.stream().map(String::strip).toList());
            var specs = new FrozenDaedalusRequirements.SystemSpecs(gpu == null ? null : gpu[0], gpu == null ? -1 : Long.parseLong(gpu[1]), ram, cpus);
            FrozenDaedalusRequirements.Verdict was = FrozenDaedalusRequirements.evaluate(specs);
            try (Scratch s = Scratch.open()) {
                MemorySegmentMachine now = judge(s, String.join("\n", smi), ram, cpus);
                assertEquals(specs, now.specs, smi.toString());
                assertEquals(was.reason(), now.reason, smi.toString());
                assertEquals(was.met(), now.enough);
            }
            if (was.met()) enough++;
        }
        assertTrue(enough > 100, "enough " + enough);
    }

    private record MemorySegmentMachine(FrozenDaedalusRequirements.SystemSpecs specs, boolean enough, String reason) {
    }

    private static MemorySegmentMachine judge(Scratch s, String smi, long ram, int cpus) {
        var m = s.bytes(sbg_machine.BYTES);
        com.stonebreak.abi.GameLibrary.check(TerrainModelAbi.sbg_machine_judge(s.of(smi), ram, cpus, m));
        return new MemorySegmentMachine(new FrozenDaedalusRequirements.SystemSpecs(NativeApi.text(sbg_machine.get_gpu(m)), sbg_machine.get_vram_mib(m),
            sbg_machine.get_ram_mib(m), sbg_machine.get_cpus(m)), sbg_machine.get_enough(m) != 0, NativeApi.text(sbg_machine.get_reason(m)));
    }

    @Test
    void settingsOfThePipeline() {
        FakeMachine machine = new FakeMachine();
        machine.install();
        try (NativeModel now = new NativeModel(machine)) {
            for (String v : new String[] {null, "", " ", "0", "1", " 3 ", "8", "99", "-4", "auto", "AUTO", "many", "2147483648", "+2", "1.5"}) {
                set("stonebreak.terrain.lanes", v);
                set("stonebreak.terrain.hostCacheMb", v);
                set("stonebreak.terrain.poolHostKeepMb", v);
                assertEquals(FrozenTileService.configuredLanes(), setting(now, TerrainModelAbi.SBG_LANES), v);
                assertEquals(FrozenTileLauncher.hostCacheBytes(), setting(now, TerrainModelAbi.SBG_HOST_CACHE_BYTES), v);
                assertEquals(FrozenTileLauncher.poolHostKeepBytes(), setting(now, TerrainModelAbi.SBG_POOL_KEEP_BYTES), v);
                set("stonebreak.tgmpipe.pinnedMb", "700");
                assertEquals(FrozenTileLauncher.hostCacheBytes(), setting(now, TerrainModelAbi.SBG_HOST_CACHE_BYTES), v);
                set("stonebreak.tgmpipe.pinnedMb", null);
            }
            for (String v : new String[] {"8G", "512m", "1.5K", "1234", " 2g ", "0", "-1M", "1e3", "1e3k", ".5G", "1e30", "-1e30G", "1d", "12f", "+4", "5."}) {
                set("stonebreak.tgmpipe.diskCache", v);
                assertEquals(FrozenTileLauncher.parseBytes(v), setting(now, TerrainModelAbi.SBG_DISK_CACHE_BYTES), v);
            }
            for (String v : new String[] {"", "G", "much", "1 2", "--1", "1e", "NaN"}) {
                set("stonebreak.tgmpipe.diskCache", v);
                assertEquals(said(() -> FrozenTileLauncher.parseBytes(v)), said(() -> {
                    long n = TerrainModelAbi.sbg_model_setting(now.model, TerrainModelAbi.SBG_DISK_CACHE_BYTES);
                    throw new IllegalStateException(n == -1 ? com.stonebreak.abi.GameLibrary.error() : "no error");
                }), "'" + v + "'");
            }
        }
    }

    private static long setting(NativeModel m, int which) {
        return TerrainModelAbi.sbg_model_setting(m.model, which);
    }

    @Test
    void readingsOfItsMemory() {
        String[] values = {"12", "\"12\"", "\" 7.9 \"", "\"x\"", "3.7", "-3.7", "1e30", "null", "{}", "[]", "true", "false", "102641958912"};
        List<String> replies = new ArrayList<>(List.of("", "not json", "{}", "{\"vram\":1}", "{\"vram\":{}}", "[]", "{\"vram\":{\"device\":\"cpu\"}}",
            "{\"vram\":{\"device\":\"cuda:1\",\"gpu\":\"NVIDIA RTX PRO 6000\",\"allocated_bytes\":1}}", "{\"vram\":{\"device\":1,\"gpu\":null}}"));
        for (String v : values) replies.add("{\"vram\":{\"process_bytes\":" + v + ",\"device_total_bytes\":" + v + ",\"peak_bytes\":5,\"device_used_bytes\":0,\"reserved_bytes\":-7}}");
        for (String reply : replies) {
            FrozenTerrainVram.Reading was = FrozenTerrainVram.parse(reply, 0);
            List<String> is = NativeModel.reading(reply);
            assertEquals(was == null ? null : List.of(String.valueOf(was.device()), String.valueOf(was.gpu()), was.processBytes() + "", was.allocatedBytes() + "",
                was.reservedBytes() + "", was.peakBytes() + "", was.deviceUsedBytes() + "", was.deviceTotalBytes() + ""), is, reply);
        }
    }

    // ---- the compiler --------------------------------------------------------------------------------------------------------------------

    private static int verify(Path folder, Map<String, String> pins) {
        try (Scratch s = Scratch.open()) {
            return TerrainModelAbi.sbg_nvrtc_verify(s.of(folder.toString()), s.of(pins(pins)));
        }
    }

    private static String pins(Map<String, String> pins) {
        StringBuilder b = new StringBuilder();
        pins.forEach((name, sha) -> b.append(name).append('=').append(sha).append('\n'));
        return b.toString();
    }

    @Test
    void thePinnedPackage() {
        String os = System.getProperty("os.name"), arch = System.getProperty("os.arch");
        try {
            for (String o : new String[] {"Linux", "Windows 11", "Mac OS X", "GNU/Linux", "", "darwin"}) {
                for (String a : new String[] {"amd64", "x86_64", "AMD64", "aarch64", ""}) {
                    System.setProperty("os.name", o);
                    System.setProperty("os.arch", a);
                    FrozenNvrtcTool.Wheel w = FrozenNvrtcTool.wheel();
                    String was = w == null ? null : w.library() + "\n" + w.url() + "\n" + w.sha256() + "\n" + w.size() + "\n" + pins(new TreeMap<>(w.files())).strip();
                    try (Scratch s = Scratch.open()) {
                        assertEquals(was, s.text((out, cap) -> TerrainModelAbi.sbg_nvrtc_wheel(s.of(o), s.of(a), out, cap)), o + " " + a);
                    }
                }
            }
        } finally {
            System.setProperty("os.name", os);
            System.setProperty("os.arch", arch);
        }
    }

    @Test
    void onlyTheRightFilesAreUsed(@TempDir Path dir) throws IOException {
        int right = 0, wrong = 0;
        Path o = dir.resolve("old"), n = dir.resolve("now");
        Files.createDirectories(o);
        Files.createDirectories(n);
        Map<String, String> pins = new TreeMap<>();
        Files.writeString(o.resolve("libnvrtc.so.12"), "compiler");
        Files.writeString(o.resolve("libnvrtc-builtins.so.12.9"), "builtins");
        for (String f : List.of("libnvrtc.so.12", "libnvrtc-builtins.so.12.9")) {
            pins.put(f, FrozenNvrtcTool.sha256(o.resolve(f)));
            Files.copy(o.resolve(f), n.resolve(f));
        }
        SplittableRandom r = new SplittableRandom(8);
        for (int i = 0; i < 400; i++) {
            for (String f : pins.keySet()) {
                int what = r.nextInt(6);
                String text = f.startsWith("libnvrtc.") ? "compiler" : "builtins";
                for (Path root : List.of(o, n)) {
                    Path p = root.resolve(f);
                    if (what == 0) Files.deleteIfExists(p);
                    if (what == 1) Files.writeString(p, text.toUpperCase());
                    if (what > 3) Files.writeString(p, text);
                    if (Files.exists(p)) Files.setLastModifiedTime(p, java.nio.file.attribute.FileTime.fromMillis(1_700_000_000_000L + (what + i % 3) * 1000L));
                }
            }
            boolean was = FrozenNvrtcTool.verify(o, pins);
            assertEquals(was ? 1 : 0, verify(n, pins), "step " + i);
            Path a = o.resolve(".verified"), b = n.resolve(".verified");
            assertEquals(Files.exists(a), Files.exists(b));
            if (Files.exists(a)) assertEquals(Files.readString(a), Files.readString(b), "step " + i);
            if (was) right++;
            else wrong++;
        }
        assertTrue(right > 50 && wrong > 50, right + " right, " + wrong + " wrong");
    }

    @Test
    void thePackageIsUnpackedTheSameWay(@TempDir Path dir) throws IOException {
        byte[] library = new byte[3_000_000], builtins = new byte[70_000], noise = new byte[40_000];
        SplittableRandom r = new SplittableRandom(4);
        for (int i = 0; i < library.length; i++) library[i] = (byte) (i % 7000 < 5000 ? i / 300 : r.nextInt(6));
        r.nextBytes(builtins);
        r.nextBytes(noise);
        for (int level : new int[] {0, 1, 6, 9}) {
            Path wheel = dir.resolve("nvrtc" + level + ".whl");
            try (OutputStream out = Files.newOutputStream(wheel); ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
                zip.setLevel(level);
                zip.setComment("PK");
                for (var e : Map.of("nvidia/cuda_nvrtc/", new byte[0], "nvidia/cuda_nvrtc/lib/libnvrtc.so.12", library, "nvidia/cuda_nvrtc/lib64/deep/builtins.so", builtins,
                    "nvidia/other/libnvrtc.so.12", noise, "nvidia/cuda_nvrtc/include/nvrtc.h", noise).entrySet()) {
                    zip.putNextEntry(new ZipEntry(e.getKey()));
                    zip.write(e.getValue());
                    zip.closeEntry();
                }
            }
            Files.write(dir.resolve("lib"), library);
            Files.write(dir.resolve("built"), builtins);
            Map<String, String> pins = Map.of("libnvrtc.so.12", FrozenNvrtcTool.sha256(dir.resolve("lib")), "builtins.so", FrozenNvrtcTool.sha256(dir.resolve("built")));
            Path o = dir.resolve("o" + level + "/12"), n = dir.resolve("n" + level + "/12");
            for (Path p : List.of(o, n)) {
                Files.createDirectories(p);
                Files.writeString(p.resolve("older"), "goes");
            }
            FrozenNvrtcTool.extract(wheel, o, pins);
            unpack(wheel, n, pins);
            assertEquals(names(o.getParent()), names(n.getParent()));
            for (String f : pins.keySet()) {
                assertArrayEquals(Files.readAllBytes(o.resolve(f)), Files.readAllBytes(n.resolve(f)), f);
                assertEquals(Files.isExecutable(o.resolve(f)), Files.isExecutable(n.resolve(f)));
            }
            // One that is not as it should be, and something that is no package at all.
            Map<String, String> others = Map.of("libnvrtc.so.12", "00", "builtins.so", "11");
            for (Path bad : List.of(wheel, dir.resolve("built"))) {
                String was = failure(() -> FrozenNvrtcTool.extract(bad, o, others));
                assertEquals(was, failure(() -> unpack(bad, n, others)));
                assertEquals(names(o.getParent()), names(n.getParent()), "what was there stays");
            }
        }
    }

    private interface Action {
        void run() throws IOException;
    }

    private static String failure(Action a) {
        try {
            a.run();
            return "it went well";
        } catch (IOException | RuntimeException e) {
            return e.getMessage();
        }
    }

    private static List<String> names(Path folder) throws IOException {
        try (var all = Files.walk(folder)) {
            return all.map(p -> folder.relativize(p).toString()).sorted().toList();
        }
    }

    private static void unpack(Path wheel, Path folder, Map<String, String> pins) {
        try (Scratch s = Scratch.open()) {
            com.stonebreak.abi.GameLibrary.check(TerrainModelAbi.sbg_nvrtc_unpack(s.of(wheel.toString()), s.of(folder.toString()), s.of(pins(pins))));
        }
    }
}
