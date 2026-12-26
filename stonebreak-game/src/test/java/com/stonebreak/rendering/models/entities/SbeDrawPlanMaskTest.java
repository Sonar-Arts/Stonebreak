package com.stonebreak.rendering.models.entities;

import com.openmason.engine.entity.model.EntityFace;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.entity.model.EntityPart;
import com.openmason.engine.entity.model.MaterialImage;
import com.openmason.engine.format.omo.MaskPlan;
import com.openmason.engine.rendering.model.IndexedDrawBatch;
import com.openmason.engine.rendering.model.draw.ModelAppearance;
import com.openmason.engine.rendering.model.draw.ModelDrawPlan;
import com.stonebreak.player.appearance.CoveredSkin;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Vertex-group masks in the game's draw plan (OpenMason #172): a body whose skin carries {@code covered_<garment>}
 * groups drops exactly the triangles wholly inside a hidden group, in every batch list (lit textured, flat / shadow /
 * wireframe untextured), resolved once per group set. The garment -> group naming is {@link CoveredSkin}'s.
 */
class SbeDrawPlanMaskTest {

    private static final MaterialImage SKIN = new MaterialImage(1, 1, new byte[]{-1, -1, -1, -1});

    @BeforeAll
    static void needsNative() {
        assumeTrue(MaskPlan.isAvailable(), () -> "native masks: " + MaskPlan.unavailableReason());
    }

    /**
     * One body part, two materials. Material 1 (skin): a torso quad (t0, t1 over 0..3, all in covered_shirt) and a
     * neck triangle t2 (2, 3, 4: 4 is outside the shirt). Material 2 (face): t3 (4, 5, 6).
     */
    private static EntityGeometry body() {
        float[] v = new float[7 * 3];
        int[] idx = {0, 1, 2, 0, 2, 3, 2, 3, 4, 4, 5, 6};
        EntityPart part = new EntityPart("body", "body", null, new Vector3f(), new Vector3f(), new Vector3f(),
                new Vector3f(1), List.of(new EntityFace(0, 1, 0, 9), new EntityFace(1, 2, 9, 3)));
        int[] keys = {0, 0, 0, 1};  // the (part, material) batch of each triangle
        MaskPlan plan = MaskPlan.create(idx, 7, keys, List.of(CoveredSkin.groupFor("Shirt")), new int[]{0, 4},
                new int[]{0, 1, 2, 3}, new float[]{1, 1, 1, 1});
        return new EntityGeometry(v, new float[14], plan.indices(), List.of(part), Map.of(1, SKIN, 2, SKIN), 0f,
                List.of(), null, null, plan);
    }

    @Test
    void hidingTheCoveredSkinDropsItsTrianglesInEveryPass() {
        EntityGeometry g = body();
        ModelDrawPlan plan = ModelDrawPlan.of(g);
        assertEquals(4, triangles(g, plan.forPart(0).textured()).size());

        ModelAppearance shirt = new ModelAppearance().setHiddenGroups(CoveredSkin.groupsFor(List.of("shirt")));
        ModelDrawPlan masked = plan.forAppearance(shirt);
        Set<List<Integer>> expected = Set.of(List.of(2, 3, 4), List.of(4, 5, 6));
        assertEquals(expected, triangles(g, masked.forPart(0).textured()), "the neck stays: no gap at the collar");
        assertEquals(expected, triangles(g, masked.forPart(0).untextured()), "shadows match the figure");
        for (IndexedDrawBatch b : masked.forPart(0).textured()) {
            int t = b.indexStart() / 3;
            assertEquals(t >= 3 ? 2 : 1, b.materialId(), "batches keep their material");
        }
        assertSame(masked, plan.forAppearance(new ModelAppearance().setHiddenGroups(List.of("covered_shirt"))),
                "resolved once per group set");
        assertSame(plan, plan.forAppearance(new ModelAppearance()), "nothing hidden = the plan itself");
        assertSame(plan, plan.forAppearance(null));
        // A garment the body has no group for hides nothing.
        assertEquals(4, triangles(g, plan.forAppearance(new ModelAppearance()
                .setHiddenGroups(CoveredSkin.groupsFor(List.of("boots")))).forPart(0).textured()).size());
    }

    @Test
    void aBodyWithoutGroupsIgnoresTheMask() {
        EntityGeometry g = new EntityGeometry(new float[9], new float[6], new int[]{0, 1, 2},
                List.of(new EntityPart("p", "p", null, new Vector3f(), new Vector3f(), new Vector3f(),
                        new Vector3f(1), List.of(new EntityFace(0, 1, 0, 3)))), Map.of(1, SKIN), 0f, List.of());
        ModelDrawPlan plan = ModelDrawPlan.of(g);
        assertSame(plan, plan.forAppearance(new ModelAppearance().setHiddenGroups(List.of("covered_shirt"))));
    }

    @Test
    void garmentNamesMapToCoveredGroups() {
        assertEquals("covered_shirt", CoveredSkin.groupFor(" Shirt "));
        assertEquals(null, CoveredSkin.groupFor(""));
        assertEquals(List.of("covered_shirt", "covered_boots"),
                new ArrayList<>(CoveredSkin.groupsFor(List.of("shirt", "Boots", "SHIRT"))));
        assertEquals(Set.of(), CoveredSkin.groupsFor(null));
    }

    private static Set<List<Integer>> triangles(EntityGeometry g, List<IndexedDrawBatch> batches) {
        Set<List<Integer>> out = new HashSet<>();
        int[] idx = g.indices();
        int count = 0;
        for (IndexedDrawBatch b : batches) {
            for (int i = b.indexStart(); i < b.indexStart() + b.indexCount(); i += 3) {
                out.add(List.of(idx[i], idx[i + 1], idx[i + 2]));
                count++;
            }
        }
        assertEquals(out.size(), count, "no triangle twice");
        return out;
    }
}
