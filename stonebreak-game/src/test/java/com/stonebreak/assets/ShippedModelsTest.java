package com.stonebreak.assets;

import com.openmason.engine.rig.RigClip;
import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.entity.model.EntityModelLoader;
import com.openmason.engine.entity.model.EntityModelSource;
import com.openmason.engine.format.container.AssetFile;
import com.stonebreak.format.ModelFiles;
import com.stonebreak.format.sbo.SBOParseResult;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Every shipped model with its variants, states and clips says what it said in 2026-12, when the Java copies of a loaded
 * model were replaced (OpenMason #222): {@code src/test/resources/models/shipped-models.txt}. After a change of the models
 * themselves, {@code -Dstonebreak.models.record=true} writes it anew. {@code -Dstonebreak.models.bench=true} measures loading
 * them.
 */
@Tag("data")
class ShippedModelsTest {

    private static final Path RESOURCES = Path.of("src/main/resources");
    private static final Path RECORDED = Path.of("src/test/resources/models/shipped-models.txt");

    /** Path under the resources to bytes. */
    private static Map<String, byte[]> files() throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        for (String folder : List.of("sbe", "sbo")) {
            List<Path> found;
            try (Stream<Path> walk = Files.walk(RESOURCES.resolve(folder))) {
                found = walk.filter(p -> p.toString().matches(".*\\.(sbe|sbo)")).sorted().toList();
            }
            for (Path p : found) out.put(RESOURCES.relativize(p).toString().replace('\\', '/'), Files.readAllBytes(p));
        }
        return out;
    }

    private static EntityModelSource unpack(String id, byte[] bytes) {
        try {
            return ModelFiles.read(id, bytes);
        } catch (IOException e) {
            return null; // a block that is only a texture
        }
    }

    @Test
    void everyModelIsWhatItWas() throws IOException {
        StringBuilder out = new StringBuilder();
        for (var file : files().entrySet()) {
            // A block that is only a texture has none.
            if (unpack(file.getKey(), file.getValue()) != null) ModelText.describe(out, file.getKey(), Figures.read(file.getKey(), file.getValue()));
            if (file.getKey().endsWith(".sbo")) states(out, file.getKey(), file.getValue());
        }
        if (Boolean.getBoolean("stonebreak.models.record")) Files.writeString(RECORDED, out);
        List<String> now = out.toString().lines().toList(), then = Files.readAllLines(RECORDED);
        for (int i = 0; i < Math.min(now.size(), then.size()); i++) assertEquals(then.get(i), now.get(i));
        assertEquals(then.size(), now.size());
    }

    /** A block's states: the models and clips its renderers build their assets from. */
    private static void states(StringBuilder out, String id, byte[] bytes) throws IOException {
        SBOParseResult sbo = SBOParseResult.read(bytes, id);
        Map<String, EntityGeometry> models = new LinkedHashMap<>();
        for (AssetFile.State state : sbo.states()) {
            if (!sbo.isModelBearing()) continue;
            EntityGeometry model = EntityModelLoader.geometry(state.content().bytes());
            models.put(state.name(), model);
            ModelText.geometry(out.append(id).append(" state ").append(state.name()).append(": "), model);
        }
        for (AssetFile.State state : sbo.states()) {
            if (state.clip() == null) continue;
            ModelText.clip(out, id + " state " + state.name(), models.get(sbo.defaultStateName()),
                RigClip.read(state.clip().bytes()));
        }
    }

    // ---- what loading costs ----

    private interface Load {
        Object run() throws IOException;
    }

    @Test
    @EnabledIfSystemProperty(named = "stonebreak.models.bench", matches = "true")
    void bench() throws IOException {
        Map<String, byte[]> files = files();
        List<EntityModelSource> entities = new ArrayList<>(), objects = new ArrayList<>();
        for (var f : files.entrySet()) {
            EntityModelSource source = unpack(f.getKey(), f.getValue());
            if (source != null) (f.getKey().endsWith(".sbe") ? entities : objects).add(source);
        }
        measure(entities.size() + " .sbe, build", 15, () -> build(entities));
        measure(objects.size() + " .sbo, build", 30, () -> build(objects));
        measure("all, unpack and build", 15, () -> {
            List<Object> all = new ArrayList<>();
            for (var f : files.entrySet()) {
                EntityModelSource source = unpack(f.getKey(), f.getValue());
                if (source != null) all.add(EntityModelLoader.build(source));
            }
            return all;
        });
        measure("all .sbo, parse", 20, () -> {
            List<Object> all = new ArrayList<>();
            for (var f : files.entrySet()) {
                if (f.getKey().endsWith(".sbo")) all.add(SBOParseResult.read(f.getValue(), f.getKey()));
            }
            return all;
        });
    }

    private static List<EntityAsset> build(List<EntityModelSource> sources) throws IOException {
        List<EntityAsset> all = new ArrayList<>();
        for (EntityModelSource s : sources) all.add(EntityModelLoader.build(s));
        return all;
    }

    /** {@code retained} counts what the result keeps beyond what was there before it. */
    private static void measure(String what, int rounds, Load load) throws IOException {
        var threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        double[] ms = new double[rounds];
        long allocated = 0;
        for (int i = -rounds; i < rounds; i++) {
            long bytes = threads.getCurrentThreadAllocatedBytes(), start = System.nanoTime();
            Object kept = load.run();
            long nanos = System.nanoTime() - start;
            java.lang.ref.Reference.reachabilityFence(kept);
            if (i >= 0) ms[i] = nanos / 1e6;
            allocated = threads.getCurrentThreadAllocatedBytes() - bytes;
        }
        Arrays.sort(ms);
        long before = used();
        Object kept = load.run();
        long retained = used() - before;
        java.lang.ref.Reference.reachabilityFence(kept);
        System.out.printf("MODELS %-24s best %7.2f ms, median %7.2f ms, allocated %8.1f KiB, retained %8.1f KiB%n", what, ms[0],
            ms[rounds / 2], allocated / 1024.0, retained / 1024.0);
    }

    private static long used() {
        for (int i = 0; i < 4; i++) {
            System.gc();
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        return Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
    }
}
