package com.stonebreak.mobs.sbe;

import com.stonebreak.rendering.models.entities.ModelInCode;
import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.entity.model.EntityAttachmentPoint;
import com.openmason.engine.entity.model.EntityModelLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link EntityModelLoader#geometry} threads OMO attachment points through to {@link EntityGeometry}, and
 * {@link EntityModelLoader#loadAttachable} decodes accessory assets across
 * formats (bare .omo, .sbo with embedded model).
 */
class SbeEntityLoaderAttachmentTest {

    @TempDir
    Path dir;

    /** Minimal valid OMO ZIP: manifest with one-triangle mesh geometry. */
    private static byte[] buildOmoBytes() throws IOException {
        String manifest = """
                {"version":"1.7","objectName":"Accessory","modelType":"cube",
                 "textureFile":"texture.omt",
                 "geometry":{"width":1,"height":1,"depth":1,"position":{"x":0,"y":0,"z":0}},
                 "mesh":{"vertices":[0,0,0,1,0,0,0,1,0],"texCoords":[0,0,1,0,0,1],
                         "indices":[0,1,2],"triangleToFaceId":[0]}}
                """;
        return zip("manifest.json", manifest.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] zip(String entryName, byte[] content, Object... moreEntries)
            throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            zos.putNextEntry(new ZipEntry(entryName));
            zos.write(content);
            zos.closeEntry();
            for (int i = 0; i < moreEntries.length; i += 2) {
                zos.putNextEntry(new ZipEntry((String) moreEntries[i]));
                zos.write((byte[]) moreEntries[i + 1]);
                zos.closeEntry();
            }
        }
        return baos.toByteArray();
    }

    @Test
    void loadAttachableDecodesBareOmoFile() throws IOException {
        Path omo = dir.resolve("acc.omo");
        Files.write(omo, buildOmoBytes());

        EntityAsset asset = GameSbeAssets.loadAttachable(omo);
        assertNotNull(asset.geometryFor(EntityAsset.DEFAULT_VARIANT));
        assertEquals(1, asset.geometryFor(EntityAsset.DEFAULT_VARIANT).parts().size());
        assertTrue(asset.clips().isEmpty());
    }

    private static final String MANIFEST = """
            {"objectId": "test:acc", "objectName": "Accessory", "objectType": "other", "objectPack": "test", "checksum": "", "author": "junit",
            """;

    @Test
    void loadAttachableExtractsEmbeddedModelFromSbo() throws IOException {
        String sboManifest = MANIFEST + "\"omoFile\": \"model.omo\"}";
        Path sbo = dir.resolve("acc.sbo");
        Files.write(sbo, zip("manifest.json", sboManifest.getBytes(StandardCharsets.UTF_8),
                "model.omo", buildOmoBytes()));

        EntityAsset asset = GameSbeAssets.loadAttachable(sbo);
        EntityGeometry geometry = asset.geometryFor(EntityAsset.DEFAULT_VARIANT);
        assertNotNull(geometry);
        assertFalse(geometry.parts().isEmpty());
    }

    @Test
    void loadAttachableRejectsTextureOnlySbo() throws IOException {
        Path sbo = dir.resolve("sprite.sbo");
        Files.write(sbo, zip("manifest.json", (MANIFEST + "\"textureFile\": \"texture.omt\"}").getBytes(StandardCharsets.UTF_8),
                "texture.omt", new byte[]{1, 2, 3}));

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> GameSbeAssets.loadAttachable(sbo));
        assertTrue(e.getCause().getMessage().contains("no model"));
    }

    private static final String TRIANGLE =
            "\"mesh\": {\"vertices\": [0,0,0, 1,0,0, 0,1,0], \"indices\": [0,1,2], \"triangleToFaceId\": [0]}";

    @Test
    void attachmentPointsAreThreadedIntoGeometry() {
        EntityGeometry geometry = ModelInCode.load(TRIANGLE + """
                , "attachmentPoints": [
                    {"id": "a1", "name": "face", "parentPartId": "p-head", "parentPartName": "head", "posY": 1.5, "posZ": 0.25,
                     "rotY": 180, "scaleX": 0.5, "scaleY": 0.5, "scaleZ": 0.5},
                    {"id": "a2", "name": "root_socket", "parentPartId": null, "parentPartName": null, "posX": 1, "posY": 2, "posZ": 3}]
                """);
        assertEquals(2, geometry.attachmentPoints().size());

        EntityAttachmentPoint face = geometry.attachmentPoints().get(0);
        assertEquals("a1", face.id());
        assertEquals("face", face.name());
        assertEquals("p-head", face.parentPartId());
        assertEquals("head", face.parentPartName());
        assertEquals(1.5f, face.localPos().y);
        assertEquals(180f, face.localRotDeg().y);
        assertEquals(0.5f, face.localScale().x);

        EntityAttachmentPoint root = geometry.attachmentPoints().get(1);
        assertNull(root.parentPartId());
        assertTrue(root.isModelRoot());
        assertEquals(3f, root.localPos().z);
        assertEquals(1f, root.localScale().y);
        assertTrue(ModelInCode.load(TRIANGLE).attachmentPoints().isEmpty());
    }

    @Test
    void orphanedMaterialImagesAreNotDecodedButReferencedImagesStillAre() throws IOException {
        // A retired editor material must not be decoded at all, even if its
        // bytes are no longer a valid image. The same bytes on a drawn face
        // must still report an asset error rather than silently disappearing.
        String looks = """
                , "faceTextures": {"mappings": [%s], "materials": [{"materialId": 7, "name": "retired", "textureFile": "material_7.png"}]}
                """;
        byte[] unused = ModelInCode.omo(TRIANGLE + looks.formatted(""), "material_7.png", new byte[]{1, 2, 3});
        assertTrue(EntityModelLoader.geometry(unused).materials().isEmpty());
        byte[] referenced = ModelInCode.omo(TRIANGLE + looks.formatted("{\"faceId\": 0, \"materialId\": 7}"),
                "material_7.png", new byte[]{1, 2, 3});
        assertThrows(IOException.class, () -> EntityModelLoader.geometry(referenced));
    }
}
