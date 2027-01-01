package com.stonebreak.rendering.models.entities;

import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.rendering.model.draw.ModelAppearance;
import com.openmason.engine.rendering.model.draw.ModelDrawPlan;
import com.openmason.engine.rig.CendaRig;
import com.stonebreak.player.appearance.CoveredSkin;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Skin under a worn garment is not drawn (OpenMason #172): a body whose skin carries {@code covered_<garment>} groups loses exactly
 * the triangles wholly inside a hidden one. Seen here is what its shadow draws; that the lit pass draws the same is the engine's
 * ctest {@code model_draw}. The names are {@link CoveredSkin}'s.
 */
class SbeDrawPlanMaskTest {

    @BeforeAll
    static void needsNative() {
        assumeTrue(CendaRig.isAvailable(), () -> "native models: " + CendaRig.unavailableReason());
    }

    /**
     * A torso (two triangles over the vertices 0 to 3, all in the shirt's group), a neck of the same skin whose vertex 4 is outside
     * it, and a face (4, 5, 6) of another material.
     */
    private static EntityGeometry body(String groups) {
        return ModelInCode.load("""
            "mesh": {"vertices": [0,0,0, 1,0,0, 1,1,0, 0,1,0, 0,2,0, 1,2,0, 1,3,0], "indices": [0,1,2, 0,2,3, 2,3,4, 4,5,6],
                     "triangleToFaceId": [0, 0, 0, 1]},
            "parts": [{"id": "body", "name": "body", "vertexCount": 7, "faceCount": 2}],
            "faceTextures": {"mappings": [{"faceId": 0, "materialId": 1}, {"faceId": 1, "materialId": 2}],
                "materials": [{"materialId": 1, "name": "skin", "baseColor": [1, 1, 1, 1]},
                              {"materialId": 2, "name": "face", "baseColor": [1, 1, 1, 1]}]}
            """ + groups);
    }

    private static Set<List<Integer>> drawn(EntityGeometry body, ModelDrawPlan plan, Collection<String> garments) {
        int[] ranges = plan.depthRanges(new ModelAppearance().setHiddenGroups(CoveredSkin.groupsFor(garments)));
        int[] indices = body.indices();
        Set<List<Integer>> out = new HashSet<>();
        int count = 0;
        for (int r = 0; r < ranges.length; r += 2) {
            for (int i = ranges[r]; i < ranges[r] + ranges[r + 1]; i += 3, count++) {
                out.add(List.of(indices[i], indices[i + 1], indices[i + 2]));
            }
        }
        assertEquals(out.size(), count, "no triangle twice");
        return out;
    }

    @Test
    void hidingTheCoveredSkinDropsItsTriangles() {
        EntityGeometry body = body("""
            , "vertexGroups": [{"name": "covered_shirt", "parts": [
                {"partId": "body", "vertices": [[0, 1], [1, 1], [2, 1], [3, 1]]}]}]
            """);
        ModelDrawPlan plan = ModelDrawPlan.of(body);
        assertEquals(4, drawn(body, plan, List.of()).size());
        assertEquals(Set.of(List.of(2, 3, 4), List.of(4, 5, 6)), drawn(body, plan, List.of("Shirt")),
            "the neck stays: no gap at the collar");
        assertEquals(4, drawn(body, plan, List.of("boots")).size(), "a garment the body has no group for");
    }

    @Test
    void aBodyWithoutGroupsIgnoresTheMask() {
        ModelDrawPlan plan = ModelDrawPlan.of(body(""));
        assertSame(plan, plan.forAppearance(new ModelAppearance().setHiddenGroups(CoveredSkin.groupsFor(List.of("shirt")))));
    }
}
