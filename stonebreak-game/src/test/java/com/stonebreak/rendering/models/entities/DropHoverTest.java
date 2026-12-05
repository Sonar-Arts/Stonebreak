package com.stonebreak.rendering.models.entities;

import com.stonebreak.rendering.player.items.voxelization.SpriteVoxelizer;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DropHoverTest {

    @Test
    void aDropSpinsAtOneRadianASecondFromItsOwnStartingAngle() {
        assertEquals(0.7f, DropRenderer.hoverAngle(0.0f, 0.7f), 1e-6f);
        assertEquals(2.7f, DropRenderer.hoverAngle(2.0f, 0.7f), 1e-6f);
    }

    @Test
    void aDropBobsAboveItsRestAndNeverSinksIntoTheGround() {
        float low = Float.MAX_VALUE, high = -Float.MAX_VALUE;
        for (int i = 0; i <= 10_000; i++) {
            float lift = DropRenderer.hoverLift(i * 0.001f);
            low = Math.min(low, lift);
            high = Math.max(high, lift);
        }
        assertTrue(low >= -1e-6f, "lowest lift " + low);
        assertEquals(2 * DropRenderer.HOVER_BOB, high, 1e-4f);
    }

    @Test
    void theBobRepeatsEveryHalfTurn() {
        for (float t = 0; t < 7; t += 0.37f) {
            assertEquals(DropRenderer.hoverLift(t), DropRenderer.hoverLift(t + (float) Math.PI), 1e-5f);
        }
    }

    @Test
    void anItemDropStandsUprightCentredOnItsSpinAxisAndRestsOnItsBox() {
        float half = 8 * SpriteVoxelizer.getSpriteScale();
        float mid = SpriteVoxelizer.getVerticalOffset();
        Vector3f bottom = DropRenderer.ITEM_DROP_FRAME.transformPosition(new Vector3f(0, mid - half, 0), new Vector3f());
        Vector3f top = DropRenderer.ITEM_DROP_FRAME.transformPosition(new Vector3f(0, mid + half, 0), new Vector3f());
        Vector3f right = DropRenderer.ITEM_DROP_FRAME.transformPosition(new Vector3f(half, mid, 0), new Vector3f());
        assertEquals(-0.5f, bottom.y, 1e-5f);
        assertEquals(0f, bottom.x, 1e-6f);
        assertEquals(0f, bottom.z, 1e-6f);
        assertEquals(DropRenderer.ITEM_DROP_SPAN, top.y - bottom.y, 1e-5f);
        assertEquals(0f, top.x, 1e-6f);
        assertEquals(DropRenderer.ITEM_DROP_SPAN / 2, right.x, 1e-5f);
        assertEquals(0f, right.z, 1e-6f);
    }
}
