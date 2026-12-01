package com.stonebreak.format.sbo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openmason.engine.entity.model.EntityModelSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SBO 1.13 generated meshes: a texture-only SBO may carry {@code mesh.omo} (and states their own
 * {@code states/<name>/mesh.omo}). Round trips with and without a mesh, state resolution, version
 * handling and the {@link SBOCodec#importEntity} fallback. The mesh bytes are opaque to the format,
 * so fakes stand in for real OMOs here (the game side builds real ones, native-gated).
 */
@Tag("regression")
class SBOMeshRoundTripTest {

    @TempDir
    Path dir;

    static final byte[] OMT = "fake-omt-default".getBytes(StandardCharsets.UTF_8);
    static final byte[] OMT_WATER = "fake-omt-water".getBytes(StandardCharsets.UTF_8);
    static final byte[] OMT_MILK = "fake-omt-milk".getBytes(StandardCharsets.UTF_8);
    static final byte[] MESH = "fake-mesh-default".getBytes(StandardCharsets.UTF_8);
    static final byte[] MESH_WATER = "fake-mesh-water".getBytes(StandardCharsets.UTF_8);

    private SBOFormat.ExportParameters params() {
        SBOFormat.ExportParameters params = new SBOFormat.ExportParameters();
        params.setObjectId("test:bucket");
        params.setObjectName("Bucket");
        params.setObjectType(SBOFormat.ObjectType.ITEM);
        params.setObjectPack("test");
        params.setAuthor("junit");
        return params;
    }

    /** Empty (default, meshed), water (own mesh) and milk (own texture, no mesh). */
    private SBOFormat.ExportParameters statedParams() throws IOException {
        SBOFormat.ExportParameters params = params();
        params.setStatesEnabled(true);
        params.setDefaultStateName("empty");
        params.setStates(List.of(
                new SBOFormat.StateSpec("empty", Files.write(dir.resolve("empty.omt"), OMT).toString()),
                new SBOFormat.StateSpec("water", Files.write(dir.resolve("water.omt"), OMT_WATER).toString()),
                new SBOFormat.StateSpec("milk", Files.write(dir.resolve("milk.omt"), OMT_MILK).toString())));
        params.setMeshBytes(MESH);
        params.setStateMeshBytes(Map.of("water", MESH_WATER));
        return params;
    }

    static String sha(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    static JsonNode manifest(Path sbo) throws IOException {
        try (ZipFile zip = new ZipFile(sbo.toFile())) {
            return new ObjectMapper().readTree(zip.getInputStream(zip.getEntry(SBOFormat.MANIFEST_FILENAME)));
        }
    }

    static List<String> entries(Path sbo) throws IOException {
        try (ZipFile zip = new ZipFile(sbo.toFile())) {
            return zip.stream().map(ZipEntry::getName).toList();
        }
    }

    @Test
    void anSboWithoutAMeshIsWrittenAsBefore() throws IOException {
        Path out = dir.resolve("plain.sbo");
        assertTrue(new SBOSerializer().exportTextureBytes(params(), OMT, out.toString()));

        assertEquals(List.of(SBOFormat.MANIFEST_FILENAME, SBOFormat.EMBEDDED_OMT_FILENAME), entries(out));
        JsonNode root = manifest(out);
        assertEquals(SBOFormat.FORMAT_VERSION, root.get("version").asText());
        assertFalse(root.has("meshFile"));
        assertFalse(root.has("meshChecksum"));

        SBOParseResult parsed = new SBOParser().parse(out);
        assertFalse(parsed.hasMesh());
        assertNull(parsed.meshBytes());
        assertNull(parsed.meshBytesFor(null));

        SBOParser.RawParse raw = new SBOParser().parseRaw(out);
        assertNull(raw.meshBytes());
        assertTrue(raw.stateMeshBytes().isEmpty());
        // Every pre-1.13 overload still round-trips it, without mesh keys.
        Path resaved = dir.resolve("plain2.sbo");
        assertTrue(new SBOSerializer().exportFromDocument(raw.manifest(), raw.defaultBytes(), raw.stateBytes(),
                raw.stateClipBytes(), raw.soundBytes(), resaved.toString()));
        assertEquals(entries(out), entries(resaved));
        assertEquals(root.properties().stream().map(Map.Entry::getKey).toList(),
                manifest(resaved).properties().stream().map(Map.Entry::getKey).toList());
    }

    @Test
    void aMeshRoundTrips() throws Exception {
        SBOFormat.ExportParameters params = params();
        params.setMeshBytes(MESH);
        Path out = dir.resolve("meshed.sbo");
        assertTrue(new SBOSerializer().exportTextureBytes(params, OMT, out.toString()));

        assertTrue(entries(out).contains(SBOFormat.EMBEDDED_MESH_FILENAME));
        JsonNode root = manifest(out);
        assertEquals(SBOFormat.EMBEDDED_MESH_FILENAME, root.get("meshFile").asText());
        assertEquals(sha(MESH), root.get("meshChecksum").asText());
        assertEquals("texture.omt", root.get("textureFile").asText(), "still a texture-only SBO");

        SBOParseResult parsed = new SBOParser().parse(out);
        assertTrue(parsed.isTextureOnly());
        assertTrue(parsed.hasMesh());
        assertArrayEquals(MESH, parsed.meshBytes());
        assertArrayEquals(MESH, parsed.meshBytesFor(null));
        assertArrayEquals(MESH, parsed.meshBytesFor("anything"), "stateless: every state is the default");
        assertEquals(new SBOFormat.MeshRef(SBOFormat.EMBEDDED_MESH_FILENAME, sha(MESH)), parsed.manifest().mesh());
        assertTrue(parsed.manifest().extensions().isEmpty(), "meshFile is a core field, never a foreign one");

        SBOParser.RawParse raw = new SBOParser().parseRaw(out);
        assertArrayEquals(MESH, raw.meshBytes());
        Path resaved = dir.resolve("meshed2.sbo");
        assertTrue(new SBOSerializer().exportFromDocument(raw.manifest(), raw.defaultBytes(), raw.stateBytes(),
                raw.stateClipBytes(), raw.soundBytes(), raw.meshBytes(), raw.stateMeshBytes(), resaved.toString()));
        assertArrayEquals(MESH, new SBOParser().parse(resaved).meshBytes());
        assertEquals(raw.manifest().mesh(), new SBOParser().parseRaw(resaved).manifest().mesh());
    }

    @Test
    void statesResolveTheirOwnMeshOnly() throws Exception {
        Path out = dir.resolve("bucket.sbo");
        assertTrue(new SBOSerializer().exportTextureBytes(statedParams(), OMT, out.toString()));

        List<String> names = entries(out);
        assertTrue(names.contains(SBOFormat.EMBEDDED_MESH_FILENAME));
        assertTrue(names.contains("states/water/mesh.omo"));
        assertFalse(names.contains("states/empty/mesh.omo"), "the default state's mesh is the top-level entry");
        assertFalse(names.contains("states/milk/mesh.omo"));

        JsonNode states = manifest(out).get("states");
        assertEquals(SBOFormat.stateMeshPath("empty"), states.get(0).get("meshFile").asText());
        assertEquals("states/water/mesh.omo", states.get(1).get("meshFile").asText());
        assertEquals(sha(MESH_WATER), states.get(1).get("meshChecksum").asText());
        assertFalse(states.get(2).has("meshFile"));
        assertFalse(states.get(2).has("meshChecksum"));

        SBOParseResult parsed = new SBOParser().parse(out);
        assertArrayEquals(MESH, parsed.meshBytesFor(null));
        assertArrayEquals(MESH, parsed.meshBytesFor("empty"));
        assertArrayEquals(MESH_WATER, parsed.meshBytesFor("water"));
        assertNull(parsed.meshBytesFor("milk"), "a state with its own picture never borrows the default mesh");
        assertArrayEquals(MESH, parsed.meshBytesFor("unknown"), "an unknown state shows the default picture");

        SBOParser.RawParse raw = new SBOParser().parseRaw(out);
        assertEquals(Map.of("empty", MESH.length, "water", MESH_WATER.length),
                Map.of("empty", raw.stateMeshBytes().get("empty").length,
                        "water", raw.stateMeshBytes().get("water").length));
        Path resaved = dir.resolve("bucket2.sbo");
        assertTrue(new SBOSerializer().exportFromDocument(raw.manifest(), raw.defaultBytes(), raw.stateBytes(),
                raw.stateClipBytes(), raw.soundBytes(), raw.meshBytes(), raw.stateMeshBytes(), resaved.toString()));
        assertEquals(names, entries(resaved));
        SBOParseResult again = new SBOParser().parse(resaved);
        assertArrayEquals(MESH_WATER, again.meshBytesFor("water"));
        assertNull(again.meshBytesFor("milk"));
        assertEquals(parsed.manifest().states(), again.manifest().states());
    }

    @Test
    void aDeclaredMeshNeedsItsBytesOnSave() throws IOException {
        SBOFormat.ExportParameters params = params();
        params.setMeshBytes(MESH);
        Path out = dir.resolve("meshed.sbo");
        assertTrue(new SBOSerializer().exportTextureBytes(params, OMT, out.toString()));
        SBOParser.RawParse raw = new SBOParser().parseRaw(out);

        // The pre-1.13 overloads carry no mesh bytes: refusing beats silently dropping the mesh.
        assertFalse(new SBOSerializer().exportFromDocument(raw.manifest(), raw.defaultBytes(), raw.stateBytes(),
                raw.stateClipBytes(), raw.soundBytes(), dir.resolve("lost.sbo").toString()));
        // Removing it is explicit: a document without the ref, and no bytes.
        Path stripped = dir.resolve("stripped.sbo");
        assertTrue(new SBOSerializer().exportFromDocument(raw.manifest().withMesh(null), raw.defaultBytes(),
                raw.stateBytes(), raw.stateClipBytes(), raw.soundBytes(), null, null, stripped.toString()));
        assertFalse(new SBOParser().parse(stripped).hasMesh());
        // Adding it is the bytes: the refs are rebuilt from them (the editor's snapshot carries none).
        Path added = dir.resolve("added.sbo");
        assertTrue(new SBOSerializer().exportFromDocument(raw.manifest().withMesh(null), raw.defaultBytes(),
                raw.stateBytes(), raw.stateClipBytes(), raw.soundBytes(), MESH, null, added.toString()));
        assertArrayEquals(MESH, new SBOParser().parse(added).meshBytes());
    }

    @Test
    void meshesAreForTextureOnlySbos() throws IOException {
        SBOFormat.MeshRef ref = new SBOFormat.MeshRef(SBOFormat.EMBEDDED_MESH_FILENAME, "");
        assertThrows(IllegalArgumentException.class, () -> new SBOFormat.Document("1.13", "test:x", "X", "block",
                "p", "c", "a", null, "now", "model.omo", null, null, List.of(), null, null, null, null, ref));
        assertThrows(IllegalArgumentException.class, () -> new SBOFormat.Document("1.13", "test:x", "X", "block",
                "p", "c", "a", null, "now", "model.omo", null, null,
                List.of(new SBOFormat.StateEntry("s", "states/s/model.omo", true, "c", null, ref)), "s",
                null, null, null));
        // A texture-only document takes it, and every copy keeps it.
        SBOFormat.Document doc = new SBOFormat.Document("1.13", "test:x", "X", "item", "p", "c", "a", null, "now",
                null, "texture.omt", null, List.of(), null, null, null, null, ref);
        assertEquals(ref, doc.withRendering(SBOFormat.Rendering.DEFAULT).mesh());
        assertEquals(ref, doc.withExtensions(null).mesh());
        assertEquals(ref, doc.withFx(null).mesh());
        assertNull(doc.withMesh(null).mesh());

        Path omo = Files.write(dir.resolve("model.omo"), "fake-omo".getBytes(StandardCharsets.UTF_8));
        SBOFormat.ExportParameters params = params();
        params.setMeshBytes(MESH);
        assertFalse(new SBOSerializer().export(params, omo, dir.resolve("block.sbo").toString()));
    }

    @Test
    void olderFilesReadUnchanged() throws IOException {
        Path old = dir.resolve("old.sbo");
        String json = """
                {"version":"1.12","objectId":"test:old","objectName":"Old","objectType":"item",
                 "objectPack":"p","checksum":"x","checksumAlgorithm":"SHA-256","author":"a",
                 "omoFile":null,"textureFile":"texture.omt"}
                """;
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(old))) {
            zos.putNextEntry(new ZipEntry(SBOFormat.MANIFEST_FILENAME));
            zos.write(json.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry(SBOFormat.EMBEDDED_OMT_FILENAME));
            zos.write(OMT);
            zos.closeEntry();
        }
        SBOParseResult parsed = new SBOParser().parse(old);
        assertEquals("1.12", parsed.manifest().version());
        assertNull(parsed.manifest().mesh());
        assertFalse(parsed.hasMesh());
        assertArrayEquals(OMT, parsed.embeddedOmtBytes());
    }

    @Test
    void aDeclaredButMissingMeshEntryIsAnError() throws IOException {
        Path broken = dir.resolve("broken.sbo");
        String json = """
                {"version":"1.13","objectId":"test:b","objectName":"B","objectType":"item",
                 "objectPack":"p","checksum":"x","author":"a","textureFile":"texture.omt","meshFile":"mesh.omo"}
                """;
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(broken))) {
            zos.putNextEntry(new ZipEntry(SBOFormat.MANIFEST_FILENAME));
            zos.write(json.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry(SBOFormat.EMBEDDED_OMT_FILENAME));
            zos.write(OMT);
            zos.closeEntry();
        }
        assertThrows(IOException.class, () -> new SBOParser().parse(broken));
        assertThrows(IOException.class, () -> new SBOParser().parseRaw(broken));
    }

    @Test
    void importEntityFallsBackToTheMesh() throws IOException {
        SBOFormat.ExportParameters params = params();
        params.setMeshBytes(MESH);
        Path meshed = dir.resolve("meshed.sbo");
        assertTrue(new SBOSerializer().exportTextureBytes(params, OMT, meshed.toString()));
        try (InputStream in = Files.newInputStream(meshed)) {
            EntityModelSource source = new SBOCodec().importEntity("meshed.sbo", in);
            assertNotNull(source);
            assertArrayEquals(MESH, source.baseModel());
        }

        Path plain = dir.resolve("plain.sbo");
        assertTrue(new SBOSerializer().exportTextureBytes(params(), OMT, plain.toString()));
        byte[] plainBytes = Files.readAllBytes(plain);
        assertThrows(IOException.class,
                () -> new SBOCodec().importEntity("plain.sbo", new ByteArrayInputStream(plainBytes)));

        // A model-bearing SBO still answers its model.
        byte[] omo = "fake-omo".getBytes(StandardCharsets.UTF_8);
        Path block = dir.resolve("block.sbo");
        SBOFormat.ExportParameters blockParams = params();
        blockParams.setObjectType(SBOFormat.ObjectType.BLOCK);
        assertTrue(new SBOSerializer().export(blockParams, Files.write(dir.resolve("m.omo"), omo), block.toString()));
        try (InputStream in = Files.newInputStream(block)) {
            assertArrayEquals(omo, new SBOCodec().importEntity("block.sbo", in).baseModel());
        }
    }
}
