package com.stonebreak.openmason.item;

import com.openmason.engine.rendering.sprite.SpriteMeshOmo;
import com.openmason.engine.rendering.sprite.SpriteMesher;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Every shipped item has the mesh of the sprite it has now (native-gated). */
class ItemMeshConverterTest {

    private static final Path ITEMS = Path.of("../stonebreak-game/src/main/resources/sbo/items");

    @BeforeAll
    static void nativeMesher() {
        assumeTrue(SpriteMesher.isAvailable(), () -> "sprite mesher unavailable: " + SpriteMesher.unavailableReason());
    }

    @Test
    void everyShippedItemCarriesItsCurrentMesh() throws Exception {
        ItemMeshConverter converter = new ItemMeshConverter(null);
        int items = 0;
        try (var files = Files.list(ITEMS)) {
            for (Path p : files.filter(f -> f.toString().endsWith(".sbo")).toList()) {
                ItemMeshConverter.Plan plan = converter.plan(p);
                assertNotNull(plan.meshBytes(), p.toString());
                // A difference means the sprite changed after its mesh was made.
                assertTrue(plan.unchanged(), p.getFileName() + ": stale mesh - rerun sbo_item_mesh (Open Mason)");
                for (ItemMeshConverter.SpriteResult s : plan.sprites()) {
                    assertTrue(s.quads() >= 6, p + " " + s);
                    assertEquals(2 * s.quads(), s.triangles(), p + " " + s);
                }
                items++;
            }
        }
        assertTrue(items > 0);
    }

    @Test
    void onlyTheMeshAndThePixelsMakeAMeshDifferent() throws Exception {
        int[] argb = new int[16 * 16];
        java.util.Arrays.fill(argb, 20, 60, 0xFF336699);
        byte[] png = SpriteMeshOmo.png(argb, 16, 16);
        var mesh = SpriteMesher.mesh(argb, 16, 16, SpriteMesher.Params.voxelCompatible());
        byte[] omo = SpriteMeshOmo.build(mesh, png, "item");

        byte[] packedAnew = uncompressed(argb);
        assertFalse(java.util.Arrays.equals(png, packedAnew), "the same picture, packed differently");
        assertTrue(ItemMeshConverter.sameMesh(omo, SpriteMeshOmo.build(mesh, packedAnew, "item")));

        int[] recoloured = argb.clone();
        recoloured[30] = 0xFF336698;
        assertFalse(ItemMeshConverter.sameMesh(omo, SpriteMeshOmo.build(mesh, SpriteMeshOmo.png(recoloured, 16, 16), "item")));
        var unmerged = SpriteMesher.mesh(argb, 16, 16, SpriteMesher.Params.voxelCompatible().withMerge(false));
        assertFalse(ItemMeshConverter.sameMesh(omo, SpriteMeshOmo.build(unmerged, png, "item")));
        assertFalse(ItemMeshConverter.sameMesh(null, omo));
        assertFalse(ItemMeshConverter.sameMesh(new byte[]{1, 2, 3}, omo), "not a mesh");
    }

    /** {@code argb} (16 x 16) as a PNG that is not compressed. */
    private static byte[] uncompressed(int[] argb) throws Exception {
        BufferedImage image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, 16, 16, argb, 0, 16);
        ImageWriter writer = ImageIO.getImageWritersByFormatName("png").next();
        ImageWriteParam param = writer.getDefaultWriteParam();
        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        param.setCompressionQuality(1f);
        var out = new ByteArrayOutputStream();
        try (var stream = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(stream);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }
}
