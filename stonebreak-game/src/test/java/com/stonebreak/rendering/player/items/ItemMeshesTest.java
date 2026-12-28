package com.stonebreak.rendering.player.items;

import com.openmason.engine.cenda.CendaKernels;
import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.entity.model.EntityModelLoader;
import com.stonebreak.format.sbo.SBOCodec;
import com.stonebreak.format.sbo.SBOFormat;
import com.stonebreak.format.sbo.SBOSerializer;
import com.stonebreak.items.ItemType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The item mesh cache builds render-ready assets from mesh OMO bytes (native-gated: the engine's geometry
 * pipeline runs in Cenda). A real OMO stands in for a generated sprite mesh: the bedrock block's model.
 */
class ItemMeshesTest {

    @TempDir
    Path dir;

    static byte[] bedrockOmo() throws IOException {
        try (InputStream in = ItemMeshesTest.class.getResourceAsStream("/sbo/blocks/SB_Bedrock.sbo")) {
            assertNotNull(in, "SB_Bedrock.sbo on the test classpath");
            try (ZipInputStream zis = new ZipInputStream(in)) {
                ZipEntry e;
                while ((e = zis.getNextEntry()) != null) {
                    if (SBOFormat.EMBEDDED_OMO_FILENAME.equals(e.getName())) {
                        return zis.readAllBytes();
                    }
                }
            }
        }
        throw new IOException("SB_Bedrock.sbo has no model.omo");
    }

    static void assertDrawable(EntityAsset asset) {
        assertNotNull(asset);
        EntityGeometry geometry = asset.geometryFor(EntityAsset.DEFAULT_VARIANT);
        assertNotNull(geometry, "default variant geometry");
        assertFalse(geometry.parts().isEmpty(), "at least the synthetic root part");
    }

    @Test
    void buildsAnAssetFromMeshBytes() throws IOException {
        assumeTrue(CendaKernels.isAvailable(), "Cenda native kernels unavailable");
        assertDrawable(ItemMeshes.build("test:item/mesh.omo", bedrockOmo()));
    }

    @Test
    void aMeshedItemSboImportsAsAnAttachableModel() throws IOException {
        assumeTrue(CendaKernels.isAvailable(), "Cenda native kernels unavailable");
        SBOFormat.ExportParameters params = new SBOFormat.ExportParameters();
        params.setObjectId("test:item");
        params.setObjectName("Item");
        params.setObjectType(SBOFormat.ObjectType.ITEM);
        params.setObjectPack("test");
        params.setAuthor("junit");
        params.setMeshBytes(bedrockOmo());
        Path sbo = dir.resolve("item.sbo");
        assertTrue(new SBOSerializer().exportTextureBytes(params, "omt".getBytes(StandardCharsets.UTF_8),
                sbo.toString()));
        try (InputStream in = Files.newInputStream(sbo)) {
            assertDrawable(EntityModelLoader.build(new SBOCodec().importEntity(sbo.toString(), in)));
        }
    }

    @Test
    void everyItemHasAMeshInEveryState() {
        assumeTrue(CendaKernels.isAvailable(), "Cenda native kernels unavailable");
        for (ItemType type : ItemType.values()) {
            assertDrawable(ItemMeshes.get(type, null));
            assertNotNull(ItemMeshes.sprite(type), type + " shows its sprite");
            for (String state : type.entry().orElseThrow().stateNames()) assertDrawable(ItemMeshes.get(type, state));
        }
        assertNull(ItemMeshes.get(null, null));
    }
}
