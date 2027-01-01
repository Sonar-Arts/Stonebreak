package com.stonebreak.gameplay;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonebreak.format.Descriptions;
import com.stonebreak.format.sbo.SBOFormat;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The shipped SBOs are kept in the pre-1.11 layout on disk (#383, user decision), but an asset saved
 * from the Open Mason editor comes out in the namespaced {@code stonebreak:gameplay} layout (the
 * Heracles coal ore did), so both are shipped. Each one must be wholly in one layout - never legacy
 * fields beside the extension. Either reads the same (OpenMason ctest {@code container}).
 */
@Tag("integration")
class SboGameplayLayoutTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Path SHIPPED = Path.of("src/main/resources/sbo");

    private static List<Path> shipped() throws IOException {
        try (Stream<Path> files = Files.walk(SHIPPED)) {
            return files.filter(p -> p.toString().endsWith(".sbo")).sorted().toList();
        }
    }

    /** The fields that older files have at the top. */
    private static List<String> gathered() throws IOException {
        List<String> out = new ArrayList<>();
        JSON.readTree(Descriptions.text(SBOFormat.class, "sbo.json")).at("/gather/fields").forEach(f -> out.add(f.asText()));
        return out;
    }

    private static JsonNode manifestJson(Path sbo) throws IOException {
        try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(sbo))) {
            for (ZipEntry e; (e = zis.getNextEntry()) != null; ) {
                if (e.getName().equals("manifest.json")) {
                    return JSON.readTree(new String(zis.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        }
        throw new AssertionError("no manifest in " + sbo);
    }

    @Test
    void shippedAssetsAreEachInOneLayout() throws IOException {
        int legacy = 0;
        int namespaced = 0;
        for (Path sbo : shipped()) {
            JsonNode root = manifestJson(sbo);
            if (root.path("extensions").has("stonebreak:gameplay")) {
                namespaced++;
                for (String field : gathered()) {
                    assertFalse(root.has(field), sbo + ": legacy " + field + " beside the stonebreak:gameplay extension");
                }
            } else if (root.hasNonNull("gameProperties")) {
                legacy++;
            }
        }
        assertTrue(legacy + namespaced > 50, "most shipped SBOs carry game data: " + legacy + " legacy + "
                + namespaced + " namespaced");
        assertTrue(legacy > namespaced, "the legacy layout stays the shipped norm (#383): " + legacy + " legacy vs "
                + namespaced + " namespaced");
    }

}
