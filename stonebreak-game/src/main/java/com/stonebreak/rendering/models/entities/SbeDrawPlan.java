package com.stonebreak.rendering.models.entities;

import com.openmason.engine.rendering.model.IndexedDrawBatch;
import com.openmason.engine.entity.model.EntityFace;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.entity.model.EntityPart;
import com.openmason.engine.rendering.model.draw.ModelAppearance;
import com.openmason.engine.rendering.model.draw.ModelDrawPlan;

import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * GL-free draw plan, compiled once per uploaded geometry and reused every frame. A model with vertex groups (OpenMason
 * #172) carries its mask plan: {@link #forAppearance} cuts every batch down to the ranges an appearance's hidden / kept
 * groups leave visible, resolved natively once per distinct group set and cached (the geometry's index buffer is the
 * mask plan's reordered one; triangles never leave their part x material batch, so the batches below stay valid).
 */
final class SbeDrawPlan {
    record PartBatches(List<IndexedDrawBatch> textured, List<IndexedDrawBatch> untextured) {}

    private final Map<EntityPart, PartBatches> parts = new IdentityHashMap<>();
    private final Set<Integer> materialIds;
    private final com.openmason.engine.format.omo.MaskPlan mask;
    private final Map<ModelAppearance.GroupMask, SbeDrawPlan> masked = new java.util.HashMap<>();

    /** A masked copy: every batch of {@code base} intersected with the visible {@code ranges}. */
    private SbeDrawPlan(SbeDrawPlan base, int[] ranges) {
        for (Map.Entry<EntityPart, PartBatches> e : base.parts.entrySet()) {
            parts.put(e.getKey(), new PartBatches(ModelDrawPlan.clip(e.getValue().textured(), ranges),
                    ModelDrawPlan.clip(e.getValue().untextured(), ranges)));
        }
        materialIds = base.materialIds;
        mask = null;
    }

    /**
     * The plan for {@code appearance}'s hidden / kept vertex groups: this plan without a mask plan or groups, else the
     * cached masked copy (GL thread only).
     */
    SbeDrawPlan forAppearance(ModelAppearance appearance) {
        if (mask == null || appearance == null) return this;
        ModelAppearance.GroupMask key = appearance.groupMask();
        if (key == null) return this;
        SbeDrawPlan plan = masked.get(key);
        if (plan == null) {
            plan = new SbeDrawPlan(this, mask.ranges(key.hidden(), key.kept()));
            masked.put(key, plan);
        }
        return plan;
    }

    SbeDrawPlan(EntityGeometry geometry) {
        mask = geometry.maskPlan();
        Set<Integer> usedMaterials = new HashSet<>();
        for (EntityPart part : geometry.parts()) {
            var textured = new IndexedDrawBatch.Builder();
            var untextured = new IndexedDrawBatch.Builder();
            for (EntityFace face : part.faces()) {
                if ((long) face.indexStart() + face.indexCount() > geometry.indices().length) {
                    throw new IllegalArgumentException("Face index range exceeds mesh: " + face.faceId());
                }
                untextured.add(0, face.indexStart(), face.indexCount());
                // Match the existing textured path: an absent texture skips
                // that face, but wireframe/solid-colour still draw its geometry.
                if (face.indexCount() > 0 && geometry.materials().containsKey(face.materialId())) {
                    textured.add(face.materialId(), face.indexStart(), face.indexCount());
                    usedMaterials.add(face.materialId());
                }
            }
            parts.put(part, new PartBatches(textured.build(), untextured.build()));
        }
        materialIds = Set.copyOf(usedMaterials);
    }

    PartBatches forPart(EntityPart part) {
        return parts.get(part);
    }

    Set<Integer> materialIds() {
        return materialIds;
    }
}
