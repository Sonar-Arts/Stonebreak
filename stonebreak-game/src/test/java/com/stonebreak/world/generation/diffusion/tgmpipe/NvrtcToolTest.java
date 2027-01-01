package com.stonebreak.world.generation.diffusion.tgmpipe;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.TerrainModelAbi;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The pinned CUDA compiler: only files with the pinned SHA-256 count as installed; nothing else is ever picked up. */
class NvrtcToolTest {

    @TempDir
    Path dir;

    private static boolean verify(Path folder, Map<String, String> pinned) {
        StringBuilder pins = new StringBuilder();
        pinned.forEach((name, sha) -> pins.append(name).append('=').append(sha).append('\n'));
        try (Scratch s = Scratch.open()) {
            return GameLibrary.check(TerrainModelAbi.sbg_nvrtc_verify(s.of(folder.toString()), s.of(pins.toString()))) != 0;
        }
    }

    private static String sha256(Path file) throws IOException {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private Map<String, String> pin(String... nameAndContent) throws IOException {
        var out = new java.util.TreeMap<String, String>();
        for (int i = 0; i < nameAndContent.length; i += 2) {
            Path f = dir.resolve(nameAndContent[i]);
            Files.writeString(f, nameAndContent[i + 1]);
            out.put(nameAndContent[i], sha256(f));
        }
        return out;
    }

    @Test
    void aCopyMatchingThePinVerifiesAndIsRecorded() throws IOException {
        Map<String, String> pinned = pin("libnvrtc.so.12", "compiler", "libnvrtc-builtins.so.12.9", "builtins");
        assertTrue(verify(dir, pinned));
        assertTrue(Files.isRegularFile(dir.resolve(".verified")), "record written");
        assertTrue(verify(dir, pinned), "and again from the record");
    }

    @Test
    void anAlteredOrMissingFileIsNotInstalled() throws IOException {
        Map<String, String> pinned = pin("libnvrtc.so.12", "compiler", "libnvrtc-builtins.so.12.9", "builtins");
        assertTrue(verify(dir, pinned));
        Files.writeString(dir.resolve("libnvrtc.so.12"), "another compiler");
        assertFalse(verify(dir, pinned), "different bytes");
        Files.writeString(dir.resolve("libnvrtc.so.12"), "compiler");
        assertTrue(verify(dir, pinned), "restored");
        Files.delete(dir.resolve("libnvrtc-builtins.so.12.9"));
        assertFalse(verify(dir, pinned), "a pinned file is missing");
    }

    @Test
    void aRecordWhoseSizeAndMtimeMatchIsTrustedWithoutRehashing() throws IOException {
        Map<String, String> pinned = pin("libnvrtc.so.12", "compiler");
        Path lib = dir.resolve("libnvrtc.so.12");
        FileTime mtime = Files.getLastModifiedTime(lib);
        // A record claiming the pinned hash for these exact size + mtime is believed (no rehash on every launch) ...
        Files.writeString(lib, "COMPILER");   // same size, different bytes
        Files.setLastModifiedTime(lib, mtime);
        Files.writeString(dir.resolve(".verified"),
                "libnvrtc.so.12|" + Files.size(lib) + "|" + mtime.toMillis() + "|" + pinned.get("libnvrtc.so.12") + "\n");
        assertTrue(verify(dir, pinned));
        // ... but any change of mtime makes it hash the file, and the bytes no longer match.
        Files.setLastModifiedTime(lib, FileTime.fromMillis(mtime.toMillis() + 1000));
        assertFalse(verify(dir, pinned));
    }

    /** CENDA_NVRTC (or any system toolkit) must not leak in: without the pinned copy and the explicit dev property it is not there. */
    @Test
    void onlyThePinnedCopyOrTheDevPropertyCounts() throws IOException {
        Path export = Files.createDirectories(dir.resolve("Models/DaedalusTGM-Exp").resolve(NativeModel.DEFAULT_MODEL).resolve("native"));
        Files.writeString(export.resolve("manifest.json"), "{}");
        String old = System.setProperty("user.dir", dir.toString());
        FakeMachine machine = new FakeMachine();
        try (NativeModel model = new NativeModel(machine)) {
            String said = model.start(f -> true);
            assertTrue(said.contains("could not download the CUDA compiler") || said.contains("no NVRTC build"), said);
        } finally {
            System.setProperty("user.dir", old);
        }
    }

    @Test
    void thisPlatformsPinNamesTheLibraryTheEngineOpens() {
        for (String os : new String[] {"Linux", "Windows 11"}) {
            try (Scratch s = Scratch.open()) {
                String[] wheel = s.text((out, cap) -> TerrainModelAbi.sbg_nvrtc_wheel(s.of(os), s.of("amd64"), out, cap)).split("\n");
                assertEquals(6, wheel.length);
                assertTrue(wheel[4].startsWith(wheel[0] + "=") || wheel[5].startsWith(wheel[0] + "="), String.join(" ", wheel));
                assertEquals(64, wheel[2].length());
                for (int i = 4; i < 6; i++) assertEquals(64, wheel[i].substring(wheel[i].indexOf('=') + 1).length(), wheel[i]);
            }
        }
    }
}
