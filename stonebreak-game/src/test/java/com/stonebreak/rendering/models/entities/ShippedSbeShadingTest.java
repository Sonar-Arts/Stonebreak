package com.stonebreak.rendering.models.entities;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.format.omo.CendaOmo;
import com.openmason.engine.rig.CendaRig;
import com.openmason.engine.rig.PackedSkin;
import com.stonebreak.mobs.sbe.GameSbeAssets;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Every shipped SBE through the engine's rig ABI 3 skin packing and OMO 1.9 shading (OpenMason #169 / #170):
 * no shipped model has a shading section yet, so none gets normals - each keeps its exact flat look (the
 * derivative face normal of {@link SbeEntityRenderer}'s lit pass) - and every vertex packs to a well-formed influence
 * range whose unorm16 weights sum to exactly 65535.
 */
class ShippedSbeShadingTest {

    private static final Path SBE = Path.of("src/main/resources/sbe");
    /** Models that ship a shading section (smooth normals); every other one keeps its exact flat look. */
    /** The rebuilt player and its outfit's garments (cut from the same smooth model, cosmetics v2). */
    private static final java.util.Set<String> SMOOTH = java.util.Set.of("/sbe/Mobs/SB_Player.sbe",
            "/sbe/Clothing/Outfit/SB_Outfit_Belt.sbe", "/sbe/Clothing/Outfit/SB_Outfit_Boots.sbe",
            "/sbe/Clothing/Outfit/SB_Outfit_Bracers.sbe", "/sbe/Clothing/Outfit/SB_Outfit_Gloves.sbe",
            "/sbe/Clothing/Outfit/SB_Outfit_Jacket.sbe", "/sbe/Clothing/Outfit/SB_Outfit_Trousers.sbe",
            "/sbe/Clothing/Outfit/SB_Outfit_Undershirt.sbe");

    private static List<String> shippedSbes() throws IOException {
        try (Stream<Path> files = Files.walk(SBE)) {
            return files.filter(p -> p.toString().endsWith(".sbe"))
                    .map(p -> "/sbe/" + SBE.relativize(p).toString().replace('\\', '/'))
                    .sorted().toList();
        }
    }

    @Test
    void everyShippedModelKeepsItsShadingAndPacksWellFormedSkins() throws IOException {
        assumeTrue(CendaOmo.isAvailable(), () -> "native model module: " + CendaOmo.unavailableReason());
        assumeTrue(CendaRig.isAvailable(), () -> "native rig: " + CendaRig.unavailableReason());
        List<String> assets = shippedSbes();
        assertFalse(assets.isEmpty(), "found the shipped SBEs under " + SBE.toAbsolutePath());
        int variants = 0;
        for (String resource : assets) {
            EntityAsset asset = GameSbeAssets.loadAttachableResource(resource);
            for (Map.Entry<String, EntityGeometry> e : asset.variants().entrySet()) {
                String where = resource + " / " + e.getKey();
                EntityGeometry g = e.getValue();
                if (SMOOTH.contains(resource)) {
                    // Authored smooth (OMO 1.9 shading section): one oct-encoded normal per vertex.
                    assertNotNull(g.normals(), where + ": the smooth model lost its normals");
                    assertEquals(g.vertices().length / 3 * 2, g.normals().length, where + ": one normal per vertex");
                } else {
                    assertEquals(null, g.normals(), where + ": no shading section = every corner flat (no normals)");
                }
                PackedSkin packed = g.rig().packed();
                int n = g.vertices().length / 3;
                assertEquals(n, packed.vertexCount(), where);
                int next = 0;
                for (int v = 0; v < n; v++) {
                    int first = packed.ranges()[v * 2], count = packed.ranges()[v * 2 + 1];
                    assertEquals(next, first, where + ": ranges laid out in vertex order");
                    assertTrue(count >= 1, where + ": every vertex has an influence");
                    int sum = 0;
                    for (int k = 0; k < count; k++) sum += Short.toUnsignedInt(packed.influences()[(first + k) * 2 + 1]);
                    assertEquals(65535, sum, where + " vertex " + v);
                    next = first + count;
                }
                assertEquals(next, packed.influenceCount(), where);
                variants++;
            }
        }
        assertTrue(variants >= assets.size());
    }
}
