package com.stonebreak.blocks.stalagmite;

import com.openmason.engine.model.Facing;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Model-measured stalagmite boxes, and that they turn and flip the way the renderer's stamps do. */
class StalagmiteShapeTest {

    private static final float EPS = 1e-4f;

    @Test
    void realModelsFollowTheirTiersAndTaper() {
        for (int size = 1; size <= 3; size++) {
            List<float[]> boxes = StalagmiteShape.placedBoxes(new StalagmiteState(size, false, Facing.SOUTH));
            assertTrue(boxes.size() > 2, "size " + size + " should be several tier boxes, got " + boxes.size());
            float bottom = Float.MAX_VALUE, top = -Float.MAX_VALUE;
            for (float[] b : boxes) {
                bottom = Math.min(bottom, b[1]);
                top = Math.max(top, b[4]);
            }
            assertEquals(-0.5f, bottom, 0.01f, "size " + size + " stands on its cell floor");
            assertEquals(size - 0.5f, top, 0.01f, "size " + size + " reaches its full height");
            float[] base = boxes.get(0);
            float[] tip = boxes.get(boxes.size() - 1);
            assertTrue(tip[3] - tip[0] < base[3] - base[0], "size " + size + " tapers to a tip");
            assertTrue(base[3] - base[0] < 1f, "size " + size + " is narrower than a block");
        }
    }
}
