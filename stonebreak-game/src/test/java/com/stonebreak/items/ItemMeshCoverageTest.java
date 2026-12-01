package com.stonebreak.items;

import com.stonebreak.items.registry.ItemRegistry;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every shipped item SBO carries a generated mesh (SBO 1.13 {@code mesh.omo}) for its default sprite and for
 * every state, so items draw lit 3D meshes rather than voxelized sprites everywhere in the world.
 */
class ItemMeshCoverageTest {

    @Test
    void everyShippedItemCarriesAMeshForEveryState() {
        List<String> missing = new ArrayList<>();
        for (ItemRegistry.ItemEntry entry : ItemRegistry.getInstance().all()) {
            if (entry.meshBytesFor(null) == null) {
                missing.add(entry.objectId());
            }
            for (String state : entry.stateNames()) {
                if (entry.meshBytesFor(state) == null) {
                    missing.add(entry.objectId() + "#" + state);
                }
            }
        }
        assertTrue(ItemRegistry.getInstance().size() > 0, "item registry loaded");
        assertTrue(missing.isEmpty(), "item SBOs without a generated mesh: " + missing);
    }
}
