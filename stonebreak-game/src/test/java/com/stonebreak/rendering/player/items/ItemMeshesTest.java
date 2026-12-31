package com.stonebreak.rendering.player.items;

import com.openmason.engine.cenda.CendaKernels;
import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.entity.model.EntityModelLoader;
import com.stonebreak.assets.SboInCode;
import com.stonebreak.format.ModelFiles;
import com.stonebreak.format.sbo.SBOFormat;
import com.stonebreak.items.ItemType;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;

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

    static byte[] bedrockOmo() throws IOException {
        try (InputStream in = ItemMeshesTest.class.getResourceAsStream("/sbo/blocks/SB_Bedrock.sbo")) {
            assertNotNull(in, "SB_Bedrock.sbo on the test classpath");
            return SBOFormat.format().read(in.readAllBytes(), "SB_Bedrock.sbo", false).content().bytes();
        }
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
        byte[] sbo = SboInCode.item("\"meshFile\": \"mesh.omo\"", "mesh.omo", bedrockOmo());
        assertDrawable(EntityModelLoader.build(ModelFiles.read("item.sbo", sbo)));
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
