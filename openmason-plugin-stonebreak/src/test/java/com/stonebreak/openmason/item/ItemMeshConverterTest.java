package com.stonebreak.openmason.item;

import com.openmason.engine.entity.model.EntityModelLoader;
import com.openmason.engine.format.omo.OMOReader;
import com.openmason.engine.rendering.sprite.SpriteMesher;
import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.format.sbo.SBOParser;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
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
                // Regeneration is byte-deterministic: a difference means the sprite changed after its mesh was made.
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
    void refusesModelBearingSbos() throws Exception {
        Path block = Path.of("../stonebreak-game/src/main/resources/sbo/blocks/SB_Bedrock.sbo");
        assumeTrue(Files.exists(block));
        assertThrows(IllegalArgumentException.class, () -> new ItemMeshConverter(null).plan(block));
    }
}
