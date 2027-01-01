package com.stonebreak.rendering.models.entities;

import com.openmason.engine.entity.model.EntityFace;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.rendering.model.draw.ModelDrawPlan;
import com.openmason.engine.rig.CendaRig;
import com.stonebreak.mobs.sbe.GameSbeAssets;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The player and hair as they ship take few draws, and not a triangle is lost or out of its order. That holds for the draws of each
 * material too: the engine's ctest {@code model_draw}, over its copies of them.
 */
class SbeDrawPlanTest {

    @BeforeAll
    static void needsNative() {
        assumeTrue(CendaRig.isAvailable(), () -> "native models: " + CendaRig.unavailableReason());
    }

    @Test
    void theShippedPlayerAndHairKeepEveryIndexInFarFewerDraws() {
        for (String name : List.of("Mobs/SB_Player", "PlayerCustomize/SB_MHair1", "PlayerCustomize/SB_MHair2")) check(name);
    }

    private static void check(String name) {
        EntityGeometry model = GameSbeAssets.loadAttachableResource("/sbe/" + name + ".sbe").geometryFor(null);
        List<EntityFace> faces = new ArrayList<>();
        for (int part = 0; part < model.parts().size(); part++) faces.addAll(model.faces(part));
        int[] ranges = ModelDrawPlan.of(model).depthRanges(null);
        assertArrayEquals(
            faces.stream().flatMapToInt(f -> IntStream.range(f.indexStart(), f.indexStart() + f.indexCount())).toArray(),
            IntStream.range(0, ranges.length / 2)
                .flatMap(r -> IntStream.range(ranges[r * 2], ranges[r * 2] + ranges[r * 2 + 1])).toArray(), name);
        assertTrue(ranges.length / 2 < faces.size() / 100, name + ": " + faces.size() + " faces, " + ranges.length / 2 + " draws");
        Set<Integer> worn = new HashSet<>();
        for (EntityFace f : faces) worn.add(f.materialId());
        worn.retainAll(model.materials().keySet());
        assertEquals(model.materials().keySet(), worn, name + ": no picture is read for nothing");
    }
}
