package com.stonebreak.openmason.item;

import com.openmason.engine.entity.model.EntityModelLoader;
import com.openmason.engine.format.omo.OMOReader;
import com.openmason.engine.rendering.sprite.SpriteMeshOmo;
import com.openmason.engine.rendering.sprite.SpriteMesher;
import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.format.sbo.SBOParser;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Item sprites -> mesh.omo inside the SBO, everything else passed through (native-gated). */
class ItemMeshConverterTest {

    private static final Path ITEMS = Path.of("../stonebreak-game/src/main/resources/sbo/items");

    @TempDir
    Path tmp;

    @BeforeAll
    static void nativeMesher() {
        assumeTrue(SpriteMesher.isAvailable(), () -> "sprite mesher unavailable: " + SpriteMesher.unavailableReason());
    }

    private Path copy(String name) throws Exception {
        Path src = ITEMS.resolve(name);
        assumeTrue(Files.exists(src), "shipped item missing: " + src);
        Path dst = tmp.resolve(name);
        Files.copy(src, dst);
        return dst;
    }

    @Test
    void statefulItemGetsAMeshPerSpriteAndKeepsEverythingElse() throws Exception {
        Path sbo = copy("SB_Bow.sbo");
        SBOParser parser = new SBOParser();
        SBOParser.RawParse before = parser.parseRaw(sbo);

        // The shipped bow already carries its meshes; re-meshing it unmerged (one quad per pixel face) gives
        // different bytes, so this exercises a real write over an existing SBO.
        ItemMeshConverter converter = new ItemMeshConverter(SpriteMesher.Params.voxelCompatible().withMerge(false));
        ItemMeshConverter.Plan plan = converter.plan(sbo);
        assertFalse(plan.unchanged());
        assertNotNull(plan.meshBytes());
        String def = before.manifest().defaultStateName();
        for (String state : before.stateBytes().keySet()) {
            if (!state.equals(def)) assertTrue(plan.stateMeshBytes().containsKey(state), state);
        }
        converter.write(plan);

        SBOParser.RawParse after = parser.parseRaw(sbo);
        assertArrayEquals(before.defaultBytes(), after.defaultBytes());
        assertEquals(before.stateBytes().keySet(), after.stateBytes().keySet());
        for (Map.Entry<String, byte[]> e : before.stateBytes().entrySet()) {
            assertArrayEquals(e.getValue(), after.stateBytes().get(e.getKey()), e.getKey());
        }
        assertEquals(before.manifest().extensions(), after.manifest().extensions());
        assertArrayEquals(plan.meshBytes(), after.meshBytes());

        SBOParseResult parsed = parser.parse(sbo);
        assertTrue(parsed.hasMesh());
        for (String state : before.stateBytes().keySet()) {
            byte[] omo = parsed.meshBytesFor(state);
            assertNotNull(omo, state);
            var geometry = EntityModelLoader.buildGeometry(new OMOReader().read(new ByteArrayInputStream(omo)));
            assertTrue(geometry.indices().length > 0, state);
        }

        assertTrue(converter.plan(sbo).unchanged(), "a second run writes nothing");
        assertFalse(new ItemMeshConverter(null).plan(sbo).unchanged(), "other parameters are a change");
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
                assertTrue(plan.unchanged(), p.getFileName() + ": stale mesh - rerun the sbo_item_mesh MCP tool");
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

    @Test
    void refusesModelBearingSbos() throws Exception {
        Path block = Path.of("../stonebreak-game/src/main/resources/sbo/blocks/SB_Bedrock.sbo");
        assumeTrue(Files.exists(block));
        assertThrows(IllegalArgumentException.class, () -> new ItemMeshConverter(null).plan(block));
    }
}
