package com.stonebreak.rendering.models.entities;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.rig.CendaRig;
import com.stonebreak.mobs.sbe.GameSbeAssets;
import org.junit.jupiter.api.Tag;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Which shipped models shade smooth: those authored with a shading section get a normal for each vertex, every other one keeps its
 * exact flat look (the face normal of {@link SbeEntityRenderer}'s lit pass).
 */
@Tag("data")
class ShippedSbeShadingTest {

    private static final Path SBE = Path.of("src/main/resources/sbe");
    /** Models that ship a shading section (smooth normals); every other one keeps its exact flat look.
     * They are the rebuilt player and its outfit's garments (cut from the same smooth model, cosmetics v2). */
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
    void everyShippedModelKeepsItsShading() throws IOException {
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
                    assertEquals(g.vertexCount() * 2, g.normals().length, where + ": one normal per vertex");
                } else {
                    assertNull(g.normals(), where + ": no shading section = every corner flat (no normals)");
                }
                variants++;
            }
        }
        assertTrue(variants >= assets.size());
    }
}
