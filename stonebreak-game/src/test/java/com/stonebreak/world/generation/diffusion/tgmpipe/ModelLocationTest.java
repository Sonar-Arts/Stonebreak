package com.stonebreak.world.generation.diffusion.tgmpipe;

import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.TerrainModelAbi;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Map;
import java.util.TreeMap;

import static com.stonebreak.world.generation.diffusion.tgmpipe.NativeModel.DEFAULT_MODEL;
import static com.stonebreak.world.generation.diffusion.tgmpipe.NativeModel.GAME;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which model folder the game loads ({@code SBG_MODEL_PATH}), when it refuses one ({@code sbg_model_problem})
 * and when the launch setup must run again ({@code sbg_setup_fingerprint}: by content, never by timestamp or path).
 */
class ModelLocationTest {

    @TempDir
    Path slm;

    @AfterEach
    void clearProperties() {
        System.clearProperty("stonebreak.tgmpipe.repoDir");
        System.clearProperty("stonebreak.tgmpipe.model");
    }

    private static void touch(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    @Test
    void defaultIsTheExp2ReleaseWithNoFallbackModel() throws IOException {
        System.setProperty("stonebreak.tgmpipe.repoDir", slm.toString());
        touch(slm.resolve("checkpoints/v4/native/manifest.json"), "an old v4 copy");
        assertEquals(DEFAULT_MODEL, GAME.place(TerrainModelAbi.SBG_MODEL_PATH), "no release in this checkout: still the release (v4 retired)");

        touch(slm.resolve(DEFAULT_MODEL).resolve("native/manifest.json"), "{}");
        assertEquals(DEFAULT_MODEL, GAME.place(TerrainModelAbi.SBG_MODEL_PATH));

        System.setProperty("stonebreak.tgmpipe.model", "checkpoints/exp2/world_exp2b");
        assertEquals("checkpoints/exp2/world_exp2b", GAME.place(TerrainModelAbi.SBG_MODEL_PATH));
    }

    @Test
    void aMissingReleaseIsAClearErrorNamingItAndGitLfs() {
        System.setProperty("stonebreak.tgmpipe.repoDir", slm.toString());
        assertEquals(DEFAULT_MODEL, GAME.place(TerrainModelAbi.SBG_MODEL_PATH));
        String problem = GAME.problem(DEFAULT_MODEL);
        assertNotNull(problem);
        assertTrue(problem.contains(DEFAULT_MODEL) && problem.contains("not installed")
                && problem.contains("git lfs pull"), problem);
    }

    @Test
    void gitLfsPointerFilesAreRefusedWithTheFix() throws IOException {
        System.setProperty("stonebreak.tgmpipe.repoDir", slm.toString());
        Path dir = slm.resolve(DEFAULT_MODEL);
        Path export = dir.resolve("native");
        String pointer = "version https://git-lfs.github.com/spec/v1\n"
                + "oid sha256:4d7a214614ab2935c943f9e0ff69d22eadbb8f32b1258daaa5e2ca24d17e2393\nsize 68271360\n";
        touch(export.resolve("manifest.json"), "{\"version\": 1}");
        touch(export.resolve("planner.cim"), "real network");
        touch(export.resolve("detail.cim"), pointer);
        touch(export.resolve("relief.cim"), pointer);
        touch(dir.resolve("detail.pt"), pointer);   // training weights: the game never reads them
        String problem = GAME.problem(DEFAULT_MODEL);
        assertNotNull(problem);
        assertTrue(problem.contains("Git LFS pointer") && problem.contains("native/detail.cim, native/relief.cim")
                && problem.contains("git lfs pull"), problem);

        touch(export.resolve("detail.cim"), "real network");
        touch(export.resolve("relief.cim"), "real network");
        assertNull(GAME.problem(DEFAULT_MODEL), "pulled: runnable (the .pt pointers do not matter)");
    }

    @Test
    void weightsWithoutTheNativeExportAreNotARunnableModel() throws IOException {
        System.setProperty("stonebreak.tgmpipe.repoDir", slm.toString());
        touch(slm.resolve(DEFAULT_MODEL).resolve("planner.pt"), "weights only");
        String problem = GAME.problem(DEFAULT_MODEL);
        assertNotNull(problem);
        assertTrue(problem.contains("native/manifest.json") && problem.contains("not installed"), problem);
    }

    @Test
    void retiredModelsAreRefusedEvenWhenAnOldCopyIsOnDisk() throws IOException {
        System.setProperty("stonebreak.tgmpipe.repoDir", slm.toString());
        touch(slm.resolve("checkpoints/v4/native/manifest.json"), "an old v4 copy");
        String problem = GAME.problem("checkpoints/v4");
        assertNotNull(problem);
        assertTrue(problem.contains("retired"), problem);
    }

    /** {@code files} and {@code facts} by their roles: the fingerprint, and what it noted as "part.role" and "file.role". */
    private static Map<String, String> fingerprint(Map<String, Path> files, Map<String, String> facts, Path stamp, Path write) {
        try (Scratch s = Scratch.open()) {
            String[] lines = s.text((out, cap) -> TerrainModelAbi.sbg_setup_fingerprint(s.of(lines(files)), s.of(lines(facts)),
                s.of(stamp == null ? null : stamp.toString()), s.of(write == null ? null : write.toString()), out, cap)).split("\n");
            Map<String, String> all = new TreeMap<>(Map.of("", lines[0]));
            for (int i = 1; i < lines.length; i++) all.put(lines[i].substring(0, lines[i].indexOf('=')), lines[i].substring(lines[i].indexOf('=') + 1));
            return all;
        }
    }

    private static String lines(Map<String, ?> map) {
        StringBuilder b = new StringBuilder();
        map.forEach((role, what) -> b.append(role).append('=').append(what).append('\n'));
        return b.toString();
    }

    @Test
    void theSetupFingerprintFollowsContentNotTimestamps() throws IOException {
        Path lib = slm.resolve("libstonebreak_terrain.so");
        Path manifest = slm.resolve("native/manifest.json");
        touch(lib, "kernels v1");
        touch(manifest, "{\"export_key\": \"a\"}");
        Map<String, Path> files = new TreeMap<>(Map.of("terrain_lib", lib, "export_manifest", manifest));
        Map<String, String> facts = Map.of("gpus", "RTX 5090 (sm 12.0)", "device", "cuda:0");

        Path stamp = slm.resolve("kernel_cache").resolve(".stonebreak-setup");
        String first = fingerprint(files, facts, null, stamp).get("");
        assertTrue(Files.readString(stamp).contains("fingerprint=" + first));
        assertEquals(first, fingerprint(files, facts, stamp, null).get(""), "unchanged: same fingerprint");

        // A rebuild that writes the same bytes (new mtime) is not a change: the file is hashed again and matches.
        Files.setLastModifiedTime(lib, FileTime.fromMillis(Files.getLastModifiedTime(lib).toMillis() + 60_000));
        assertEquals(first, fingerprint(files, facts, stamp, null).get(""), "touched, same bytes");

        // The same bytes at another path (a moved checkout, a fresh clone) are not a change either.
        Path moved = slm.resolve("elsewhere/libstonebreak_terrain.so");
        touch(moved, "kernels v1");
        Map<String, Path> movedFiles = new TreeMap<>(files);
        movedFiles.put("terrain_lib", moved);
        assertEquals(first, fingerprint(movedFiles, facts, stamp, null).get(""), "moved, same bytes");

        touch(lib, "kernels v2!");   // another length: a write within the same millisecond would look untouched
        assertNotEquals(first, fingerprint(files, facts, stamp, null).get(""), "new library bytes");
        touch(lib, "kernels v1");
        touch(manifest, "{\"export_key\": \"new\"}");
        assertNotEquals(first, fingerprint(files, facts, stamp, null).get(""), "a new export");
        touch(manifest, "{\"export_key\": \"a\"}");
        assertNotEquals(first, fingerprint(files, Map.of("gpus", "RTX 4090 (sm 8.9)", "device", "cuda:0"), stamp, null).get(""),
            "another GPU architecture");
        assertEquals(first, fingerprint(files, facts, stamp, null).get(""), "back to the original");

        Map<String, Path> missing = new TreeMap<>(files);
        missing.put("nvrtc", slm.resolve("no-such-lib.so"));
        assertNotEquals(first, fingerprint(missing, facts, stamp, null).get(""), "a missing file counts");
    }

    @Test
    void aStampRecordWithMatchingSizeAndMtimeIsTrustedWithoutRehashing() throws IOException {
        Path lib = slm.resolve("libcenda_kernels.so");
        touch(lib, "engine");
        Map<String, Path> files = Map.of("engine_lib", lib);
        String record = fingerprint(files, Map.of(), null, null).get("file.engine_lib");
        assertTrue(record.startsWith(lib + "|6|") && record.length() - record.lastIndexOf('|') == 65, record);

        // A record whose path, size and mtime match is reused as is: that is what keeps an unchanged launch cheap.
        Path forged = slm.resolve("forged");
        Files.writeString(forged, "file.engine_lib=" + record.substring(0, record.lastIndexOf('|') + 1).replace("\\", "\\\\") + "0000\n");
        assertEquals("0000", fingerprint(files, Map.of(), forged, null).get("part.engine_lib"));
    }
}
