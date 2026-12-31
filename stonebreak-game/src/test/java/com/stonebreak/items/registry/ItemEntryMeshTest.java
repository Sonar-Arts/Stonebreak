package com.stonebreak.items.registry;

import com.stonebreak.assets.SboInCode;
import com.stonebreak.format.sbo.SBOParseResult;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which generated mesh (SBO 1.13) an item draws for a state: the default mesh for the default, a null/unknown
 * state or a stateless item; a state's own mesh for that state; and nothing for a state with its own picture
 * but no mesh (it must not borrow the default mesh, a different picture - it is not drawn).
 */
class ItemEntryMeshTest {

    static final byte[] OMT = "omt-empty".getBytes(StandardCharsets.UTF_8);
    static final byte[] MESH = "mesh-empty".getBytes(StandardCharsets.UTF_8);
    static final byte[] MESH_WATER = "mesh-water".getBytes(StandardCharsets.UTF_8);

    private static ItemRegistry.ItemEntry entry(String fields, Object... entries) {
        SBOParseResult parsed = SboInCode.read(fields, entries);
        assertTrue(parsed.isTextureOnly(), "a meshed item is still texture-only, so the registry keeps it");
        return new ItemRegistry.ItemEntry(parsed.getObjectId(), parsed.getObjectName(), null, parsed);
    }

    @Test
    void statesDrawOnlyTheirOwnMesh() {
        ItemRegistry.ItemEntry entry = entry("""
                "meshFile": "mesh.omo", "defaultState": "empty", "states": [
                  {"name": "empty", "file": "states/empty/texture.omt"},
                  {"name": "water", "file": "states/water/texture.omt", "meshFile": "states/water/mesh.omo"},
                  {"name": "milk", "file": "states/milk/texture.omt"}]""",
                "mesh.omo", MESH, "states/water/texture.omt", OMT, "states/water/mesh.omo", MESH_WATER, "states/milk/texture.omt", OMT);

        assertTrue(entry.hasMesh());
        assertArrayEquals(MESH, entry.meshBytesFor(null));
        assertArrayEquals(MESH, entry.meshBytesFor(""));
        assertArrayEquals(MESH, entry.meshBytesFor("empty"));
        assertArrayEquals(MESH_WATER, entry.meshBytesFor("water"));
        assertNull(entry.meshBytesFor("milk"), "milk has its own picture and no mesh");
        assertArrayEquals(MESH, entry.meshBytesFor("lava"), "unknown state = default picture = default mesh");
        assertArrayEquals(entry.omtBytesFor("lava"), entry.omtBytesFor(null), "(the texture falls back the same way)");
    }

    @Test
    void aStatelessItemHasOneMeshOrNone() {
        ItemRegistry.ItemEntry entry = entry("\"meshFile\": \"mesh.omo\"", "mesh.omo", MESH);
        assertTrue(entry.hasMesh());
        assertArrayEquals(MESH, entry.meshBytesFor(null));
        assertArrayEquals(MESH, entry.meshBytesFor("anything"));

        ItemRegistry.ItemEntry plain = entry("");
        assertFalse(plain.hasMesh());
        assertNull(plain.meshBytesFor(null));
    }
}
