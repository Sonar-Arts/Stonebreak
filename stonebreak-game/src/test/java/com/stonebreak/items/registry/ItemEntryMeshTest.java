package com.stonebreak.items.registry;

import com.stonebreak.format.sbo.SBOFormat;
import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.format.sbo.SBOParser;
import com.stonebreak.format.sbo.SBOSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which generated mesh (SBO 1.13) an item draws for a state: the default mesh for the default, a null/unknown
 * state or a stateless item; a state's own mesh for that state; and nothing for a state with its own picture
 * but no mesh (it must not borrow the default mesh, a different picture - it draws its voxelized sprite).
 */
class ItemEntryMeshTest {

    @TempDir
    Path dir;

    static final byte[] OMT = "omt-empty".getBytes(StandardCharsets.UTF_8);
    static final byte[] MESH = "mesh-empty".getBytes(StandardCharsets.UTF_8);
    static final byte[] MESH_WATER = "mesh-water".getBytes(StandardCharsets.UTF_8);

    private SBOFormat.ExportParameters params() {
        SBOFormat.ExportParameters params = new SBOFormat.ExportParameters();
        params.setObjectId("test:bucket");
        params.setObjectName("Bucket");
        params.setObjectType(SBOFormat.ObjectType.ITEM);
        params.setObjectPack("test");
        params.setAuthor("junit");
        return params;
    }

    private ItemRegistry.ItemEntry entry(SBOFormat.ExportParameters params) throws IOException {
        Path out = dir.resolve("item.sbo");
        assertTrue(new SBOSerializer().exportTextureBytes(params, OMT, out.toString()));
        SBOParseResult parsed = new SBOParser().parse(out);
        assertTrue(parsed.isTextureOnly(), "a meshed item is still texture-only, so the registry keeps it");
        return new ItemRegistry.ItemEntry(parsed.getObjectId(), parsed.getObjectName(), null, parsed);
    }

    @Test
    void statesDrawOnlyTheirOwnMesh() throws IOException {
        SBOFormat.ExportParameters params = params();
        params.setStatesEnabled(true);
        params.setDefaultStateName("empty");
        params.setStates(List.of(
                new SBOFormat.StateSpec("empty", Files.write(dir.resolve("e.omt"), OMT).toString()),
                new SBOFormat.StateSpec("water", Files.write(dir.resolve("w.omt"), "omt-water".getBytes()).toString()),
                new SBOFormat.StateSpec("milk", Files.write(dir.resolve("m.omt"), "omt-milk".getBytes()).toString())));
        params.setMeshBytes(MESH);
        params.setStateMeshBytes(Map.of("water", MESH_WATER));
        ItemRegistry.ItemEntry entry = entry(params);

        assertTrue(entry.hasMesh());
        assertArrayEquals(MESH, entry.meshBytesFor(null));
        assertArrayEquals(MESH, entry.meshBytesFor(""));
        assertArrayEquals(MESH, entry.meshBytesFor("empty"));
        assertArrayEquals(MESH_WATER, entry.meshBytesFor("water"));
        assertNull(entry.meshBytesFor("milk"), "milk has its own picture and no mesh: voxel sprite");
        assertArrayEquals(MESH, entry.meshBytesFor("lava"), "unknown state = default picture = default mesh");
        assertArrayEquals(entry.omtBytesFor("lava"), entry.omtBytesFor(null), "(the texture falls back the same way)");
    }

    @Test
    void aStatelessItemHasOneMeshOrNone() throws IOException {
        SBOFormat.ExportParameters meshed = params();
        meshed.setMeshBytes(MESH);
        ItemRegistry.ItemEntry entry = entry(meshed);
        assertTrue(entry.hasMesh());
        assertArrayEquals(MESH, entry.meshBytesFor(null));
        assertArrayEquals(MESH, entry.meshBytesFor("anything"));

        ItemRegistry.ItemEntry plain = entry(params());
        assertFalse(plain.hasMesh());
        assertNull(plain.meshBytesFor(null));
    }
}
