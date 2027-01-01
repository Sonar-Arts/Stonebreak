package com.stonebreak.world.generation.diffusion.tgmpipe;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.frozen.FrozenModelSetup;
import com.stonebreak.frozen.FrozenTerrainPipe;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.SplittableRandom;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The setup at the start of the game, on machines that are made up: libstonebreak against the Java before it. Both go through the same story in the
 * same folder; what the screen sees is taken down at every step, and the files they leave are compared.
 */
class ModelSetupParityTest {

    private static final String[] PROPERTIES = {"stonebreak.modelSetup", "stonebreak.modelSetup.force", "stonebreak.modelSetup.skipGpuCheck",
        "stonebreak.terrain.nvrtc", "stonebreak.tgmpipe.device", "stonebreak.daedalus.requirements", "stonebreak.tgmpipe.model", "stonebreak.tgmpipe.logDir",
        "stonebreak.terrain.cendaLib"};
    private static final String USER_DIR = System.getProperty("user.dir"), OS = System.getProperty("os.name");

    @AfterEach
    void clear() {
        for (String p : PROPERTIES) System.clearProperty(p);
        System.setProperty("user.dir", USER_DIR);
        System.setProperty("os.name", OS);
    }

    /** One of the two setups. */
    private interface Side {
        List<String> look();

        void start(boolean again);

        /** What a world would be told that waits for it. */
        String waited();
    }

    private static final class Old implements Side {
        final FrozenModelSetup setup = new FrozenTerrainPipe().setup;

        @Override
        public List<String> look() {
            FrozenModelSetup.Snapshot s = setup.snapshot();
            List<String> out = new ArrayList<>();
            out.add("outcome " + s.outcome().ordinal() + " work " + s.workNeeded() + " shows " + setup.shouldShowScreen());
            out.add("activity " + s.activity());
            out.add("message " + s.message());
            for (var step : s.steps()) out.add(step.id().ordinal() + " " + step.status().ordinal() + " " + step.fraction() + " " + step.detail());
            return out;
        }

        @Override
        public void start(boolean again) {
            if (again) setup.retry();
            else setup.start();
        }

        @Override
        public String waited() {
            String said = null;
            try {
                setup.awaitUsable(f -> { });
            } catch (RuntimeException e) {
                said = e.getMessage();
            }
            // It writes its log out after it has said that it is done.
            for (Thread t : Thread.getAllStackTraces().keySet()) {
                try {
                    if (t.getName().equals("model-setup")) t.join();
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            }
            return said;
        }
    }

    private record Now(NativeModel model) implements Side {
        @Override
        public List<String> look() {
            return model.setup();
        }

        @Override
        public void start(boolean again) {
            GameLibrary.check(again ? TerrainModelAbi.sbg_setup_retry(model.model) : TerrainModelAbi.sbg_setup_start(model.model));
        }

        @Override
        public String waited() {
            return model.waitForSetup(f -> true);
        }
    }

    /** What happens on a machine: a change of it, and the setup after it, more than once. */
    private record Story(String name, List<Consumer<Stage>> launches) {
        @SafeVarargs
        static Story of(String name, Consumer<Stage>... launches) {
            return new Story(name, List.of(launches));
        }
    }

    private static final class Stage {
        final Path root;
        FakeMachine machine = new FakeMachine();
        FakeTerrain terrain = new FakeTerrain();

        Stage(Path root) {
            this.root = root;
            machine.terrain = terrain;
        }

        void file(String name, String text) {
            try {
                Path p = root.resolve(name);
                Files.createDirectories(p.getParent());
                Files.writeString(p, text);
                Files.setLastModifiedTime(p, FileTime.fromMillis(1_700_000_000_123L + text.hashCode() % 1000));
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }

        void remove(String name) {
            try (Stream<Path> all = Files.exists(root.resolve(name)) ? Files.walk(root.resolve(name)) : Stream.empty()) {
                for (Path p : all.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(p);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }

        void set(String property, String value) {
            if (value == null) System.clearProperty(property);
            else System.setProperty(property, value);
        }

        /** Everything as it should be. */
        void well() {
            file("lib/engine.so", "engine 1");
            file("lib/terrain.so", "terrain 1");
            file("lib/nvrtc.so", "compiler");
            file(MODEL + "/native/manifest.json", "{\"export_key\":\"k1\"}");
            file(MODEL + "/native/planner.cim", "network");
            machine.engine = root.resolve("lib/engine.so");
            machine.library = root.resolve("lib/terrain.so");
            set("stonebreak.terrain.nvrtc", root.resolve("lib/nvrtc.so").toString());
            set("stonebreak.tgmpipe.device", "cuda:3");
        }
    }

    private static final String MODEL = "Models/DaedalusTGM-Exp/checkpoints/exp2-r3";

    private static final List<Story> STORIES = List.of(
        Story.of("all is well, then nothing has changed", Stage::well, s -> { }),
        Story.of("something changes each time", Stage::well, s -> s.file("lib/terrain.so", "terrain 2"), s -> s.file(MODEL + "/native/manifest.json", "{}"),
            s -> s.machine.program = c -> c.equals(FakeMachine.MEMORY) ? "A, 9000\nB, 24000\n" : "A, 8.9\nB, with comma, 9.0\nC\n",
            s -> s.set("stonebreak.tgmpipe.device", "cuda:0"), s -> s.set("stonebreak.tgmpipe.device", "metal"), s -> s.remove("Models/kernel_cache"),
            s -> s.machine.engine = null),
        Story.of("the same bytes at another time and place", Stage::well, s -> {
            try {
                Files.setLastModifiedTime(s.root.resolve("lib/terrain.so"), FileTime.fromMillis(1_800_000_000_000L));
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
            s.file("elsewhere/engine.so", "engine 1");
            s.set("stonebreak.terrain.cendaLib", s.root.resolve("elsewhere/engine.so").toString());
        }),
        Story.of("once more by force", Stage::well, s -> s.set("stonebreak.modelSetup.force", "true")),
        Story.of("no card", s -> {
            s.well();
            s.machine.program = c -> null;
        }, s -> { }, Stage::well),
        Story.of("no driver", s -> {
            s.well();
            s.machine.noProgram = "Cannot run program \"nvidia-smi\": error=2";
            s.set("stonebreak.daedalus.requirements", "OFF");
        }, s -> s.set("stonebreak.modelSetup.skipGpuCheck", "true")),
        Story.of("a card that says nothing of itself", s -> {
            s.well();
            s.machine.program = c -> c.equals(FakeMachine.MEMORY) ? "Big, 24564\n" : "\n \n";
        }),
        Story.of("too small a machine", s -> {
            s.well();
            s.machine.program = c -> "Small, 4096\n";
            s.machine.ram = 8_000;
            s.machine.cpus = 4;
        }),
        Story.of("off", s -> {
            s.well();
            s.set("stonebreak.modelSetup", "off");
        }),
        Story.of("no model", s -> {
            s.well();
            s.remove(MODEL);
        }, s -> s.set("stonebreak.tgmpipe.model", "checkpoints/v4"), s -> s.set("stonebreak.tgmpipe.model", null), Stage::well),
        Story.of("pointers", s -> {
            s.well();
            s.file(MODEL + "/native/relief.cim", "version https://git-lfs.github.com/spec/v1\n");
        }),
        Story.of("no terrain library", s -> {
            s.well();
            s.machine.noTerrain = "libstonebreak_terrain not found";
            s.machine.library = null;
        }, s -> s.machine.noTerrain = null),
        Story.of("it does not open", s -> {
            s.well();
            s.terrain.failOpen = "out of memory \"x\"";
        }, s -> s.terrain.failOpen = null),
        Story.of("it does not compile", s -> {
            s.well();
            s.terrain.failWarmup = "NVRTC_ERROR_COMPILATION";
        }, s -> s.terrain.failWarmup = null),
        Story.of("a broken manifest", s -> {
            s.well();
            s.file(MODEL + "/native/manifest.json", "{\"export_key\":");
        }),
        Story.of("the compiler is not there", s -> {
            s.well();
            s.set("stonebreak.terrain.nvrtc", null);
        }, s -> {
            s.machine.status = 200;
            s.machine.file = new byte[200_000];
        }, s -> System.setProperty("os.name", "Mac OS X")),
        Story.of("half a compiler", s -> {
            s.well();
            s.set("stonebreak.terrain.nvrtc", " ");
            s.file("Models/tools/nvrtc/12.9.86/libnvrtc.so.12", "another");
            s.file("Models/tools/nvrtc/12.9.86/libnvrtc-builtins.so.12.9", "another");
        }),
        Story.of("logs elsewhere", s -> {
            s.well();
            s.set("stonebreak.tgmpipe.logDir", s.root.resolve("my logs").toString());
            s.file("Models/kernel_cache/.stonebreak-setup", "fingerprint=\\u00e4\nno separator\n a = b\\\n   c\n!x\nfile.nvrtc:\\ \\=\n");
        }),
        Story.of("a broken stamp", s -> {
            s.well();
            s.file("Models/kernel_cache/.stonebreak-setup", "fingerprint=\\u00e\n");
        }));

    private static String plain(String s) {
        // What takes time, and how each language names what went wrong.
        return s.replaceAll("\\d+\\.\\d s", "N s").replaceAll("setup, \\S+ ===", "setup, NOW ===").replace("java.lang.IllegalArgumentException: ", "");
    }

    /** What the screen saw and what is on disk afterwards. */
    private List<String> play(Path root, Story story, Function2<Stage, Side> make) throws IOException, InterruptedException {
        List<String> seen = new ArrayList<>();
        Stage stage = new Stage(root);
        System.setProperty("user.dir", root.toString());
        int n = 0;
        for (Consumer<Stage> launch : story.launches) {
            FakeMachine was = stage.machine;
            launch.accept(stage);
            // Each start of the game is a machine of its own; the last one's answers go on.
            FakeMachine m = stage.machine;
            FakeTerrain t = new FakeTerrain();
            t.failOpen = stage.terrain.failOpen;
            t.failWarmup = stage.terrain.failWarmup;
            FakeMachine run = new FakeMachine();
            Side[] side = new Side[1];
            Consumer<String> note = what -> {
                seen.add("-- " + what);
                if (side[0] != null) side[0].look().forEach(l -> seen.add(plain(l)));
            };
            run.program = c -> {
                note.accept(c);
                return m.program.apply(c);
            };
            run.noProgram = m.noProgram;
            run.status = m.status;
            run.file = m.file;
            run.noTerrain = m.noTerrain;
            run.engine = m.engine;
            run.library = m.library;
            run.ram = m.ram;
            run.cpus = m.cpus;
            run.terrain = new FakeTerrain() {
                {
                    failOpen = t.failOpen;
                    failWarmup = t.failWarmup;
                }
            };
            side[0] = make.apply(stage, run);
            for (int attempt = 0; attempt < 2; attempt++) {
                side[0].start(attempt > 0);
                String waited = side[0].waited();
                note.accept("launch " + n + " attempt " + attempt + " waited: " + (waited == null ? null : plain(waited)));
            }
            run.terrain.calls.forEach(c -> seen.add("terrain " + c));
            if (side[0] instanceof Now now) now.model.close();
            n++;
        }
        try (Stream<Path> all = Files.walk(root)) {
            for (Path p : all.filter(Files::isRegularFile).sorted().toList()) {
                List<String> lines = Files.readAllLines(p, java.nio.charset.StandardCharsets.ISO_8859_1);
                // the time a stamp was written
                if (p.endsWith(".stonebreak-setup") && lines.size() > 1 && lines.get(1).startsWith("#")) {
                    assertTrue(lines.get(1).matches("#[A-Z][a-z]{2} [A-Z][a-z]{2} \\d\\d \\d\\d:\\d\\d:\\d\\d \\S+ \\d{4}"), lines.get(1));
                    lines.remove(1);
                }
                lines.stream().filter(l -> !l.startsWith("\tat ")).forEach(l -> seen.add(root.relativize(p) + ": " + plain(l)));
            }
        }
        return seen;
    }

    private interface Function2<A, R> {
        R apply(A a, FakeMachine m);
    }

    @Test
    void everyStoryGoesTheSameWay(@TempDir Path dir) throws Exception {
        Map<String, Integer> outcomes = new TreeMap<>();
        for (Story story : STORIES) {
            Path root = Files.createDirectories(dir.resolve("game"));
            List<String> was = play(root, story, (stage, m) -> {
                m.install();
                return new Old();
            });
            clear();
            new Stage(root).remove("");
            Files.createDirectories(root);
            List<String> is = play(root, story, (stage, m) -> new Now(new NativeModel(m)));
            clear();
            new Stage(root).remove("");
            FakeMachine.same(was, is, story.name);
            was.stream().filter(l -> l.startsWith("outcome")).forEach(l -> outcomes.merge(l, 1, Integer::sum));
        }
        for (int o = 1; o <= 4; o++) {
            int outcome = o;
            assertTrue(outcomes.keySet().stream().anyMatch(l -> l.startsWith("outcome " + outcome)), outcomes.toString());
        }
        assertTrue(outcomes.containsKey("outcome 2 work false shows false") && outcomes.containsKey("outcome 3 work false shows false"), outcomes.toString());
    }

    // ---- fingerprints ----------------------------------------------------------------------------------------------------------------------

    private static String lines(Map<String, ?> map) {
        StringBuilder b = new StringBuilder();
        map.forEach((k, v) -> b.append(k).append('=').append(v == null ? "" : v).append('\n'));
        return b.toString();
    }

    private static String fingerprint(Map<String, Path> files, Map<String, String> facts, Path stamp, Path write) {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> TerrainModelAbi.sbg_setup_fingerprint(s.of(lines(files)), s.of(lines(facts)), s.of(stamp == null ? null : stamp.toString()),
                s.of(write == null ? null : write.toString()), out, cap));
        }
    }

    private static String said(Supplier<?> call) {
        try {
            return String.valueOf(call.get());
        } catch (RuntimeException e) {
            return "! " + e.getMessage();
        }
    }

    @Test
    void fingerprintsAndTheirStamps(@TempDir Path dir) throws IOException {
        Path a = dir.resolve("a \u00e4:=#.so"), b = dir.resolve("b.so");
        Files.writeString(a, "one");
        Files.write(b, new byte[100_000]);
        SplittableRandom r = new SplittableRandom(6);
        Map<String, Path> files = new TreeMap<>();
        files.put("a", a);
        files.put("b", b);
        files.put("gone", dir.resolve("gone"));
        files.put("none", null);
        Map<String, String> facts = new TreeMap<>(Map.of("gpus", " RTX 5090 (sm 12.0);\u00dcber\u2603\uD83D\uDE00\t!", "device", "cuda:0"));
        Path o = dir.resolve("old/stamp"), n = dir.resolve("now/stamp");
        for (int i = 0; i < 30; i++) {
            if (i % 3 == 1) Files.write(b, new byte[r.nextInt(300)]);
            if (i % 5 == 1) Files.setLastModifiedTime(a, FileTime.fromMillis(r.nextLong(2_000_000_000_000L)));
            Properties stamp = FrozenModelSetup.readStamp(o);
            FrozenModelSetup.Fingerprint was = FrozenModelSetup.fingerprint(files, facts, stamp);
            StringBuilder text = new StringBuilder(was.value());
            was.parts().forEach((k, v) -> text.append("\npart.").append(k).append('=').append(v));
            was.records().forEach((k, v) -> text.append("\nfile.").append(k).append('=').append(v));
            // It reads the other's stamp, and writes the same one.
            assertEquals(text.toString(), fingerprint(files, facts, i == 0 ? null : o, n), "step " + i);
            FrozenModelSetup.writeStamp(o, was);
            assertEquals(Files.readAllLines(o).stream().skip(2).toList(), Files.readAllLines(n).stream().skip(2).toList());
            assertEquals(Files.readAllLines(o).getFirst(), Files.readAllLines(n).getFirst());
            assertEquals(stamp(n), stamp(o));
        }
    }

    private static Properties stamp(Path p) {
        return FrozenModelSetup.readStamp(p);
    }

    /** What is in a stamp somebody has written by hand: seen through the records a fingerprint believes. */
    @Test
    void anyStampIsReadAsJavaReadsIt(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("f"), stamp = dir.resolve("stamp");
        Files.writeString(file, "text");
        Files.setLastModifiedTime(file, FileTime.fromMillis(1_700_000_000_000L));
        String id = file + "|4|1700000000000|";
        String[] parts = {"file.x", "=", ":", " ", "\\", "\n", "\r\n", "\\u0041", "\\u00", "\t", "#", "!", id, "ab", "\\=", "\\r", "\\t", "\\:", "\f", "\\\n  ", "\u00e9"};
        SplittableRandom r = new SplittableRandom(9);
        int believed = 0, broken = 0;
        for (int i = 0; i < 20_000; i++) {
            StringBuilder b = new StringBuilder(r.nextBoolean() ? "file.x=" + id : "");
            for (int n = r.nextInt(9); n > 0; n--) b.append(parts[r.nextInt(parts.length)]);
            Files.write(stamp, b.toString().getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
            String was = said(() -> FrozenModelSetup.fingerprint(Map.of("x", file), Map.of(), FrozenModelSetup.readStamp(stamp)).records().get("x"));
            String is = said(() -> fingerprint(Map.of("x", file), Map.of(), stamp, null).replaceAll("(?s)^.*?\nfile\\.x=", ""));
            assertEquals(was, is, b.toString());
            if (was.startsWith("!")) broken++;
            else if (!was.endsWith("982d9e3eb996f559e633f4d194def3761d909f5a3b647d1a851fead67c32c9d1")) believed++;
        }
        assertTrue(believed > 2000 && broken > 500, believed + " believed, " + broken + " broken");
    }
}
