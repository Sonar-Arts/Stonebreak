package com.stonebreak.blocks.stairs;

import com.stonebreak.blocks.BlockMeta;
import com.openmason.engine.model.Facing;
import com.stonebreak.blocks.SboFacing;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Stairs on the generic facing: placement still ascends the way the placer looks, the step profile maps back into
 * the authored model exactly as the stamp is turned.
 */
class StairStateTest {

    private static final float EPS = 1e-6f;

    @Test
    void placementAscendsTheWayThePlacerLooks() {
        // Camera convention: yaw 0 looks +X (east), yaw 90 looks +Z (south). The generic facing turns the low
        // front step toward the placer, so the staircase climbs away from them, the way they look.
        assertEquals(Facing.EAST, StairState.ascending(SboFacing.placedFacing(0f)));
        assertEquals(Facing.SOUTH, StairState.ascending(SboFacing.placedFacing(90f)));
        assertEquals(Facing.WEST, StairState.ascending(SboFacing.placedFacing(180f)));
        assertEquals(Facing.NORTH, StairState.ascending(SboFacing.placedFacing(270f)));
        // Off-axis looks resolve to the dominant horizontal axis.
        assertEquals(Facing.EAST, StairState.ascending(SboFacing.placedFacing(40f)));
        assertEquals(Facing.SOUTH, StairState.ascending(SboFacing.placedFacing(50f)));
        // A look vector gives the same answer as the equivalent yaw.
        assertEquals(Facing.NORTH, StairState.ascending(SboFacing.placedFacing(0.1f, -0.9f)));
    }

    @Test
    void climbingNamesTheGenericFacingOfThatStaircase() {
        for (Facing climb : Facing.values()) {
            String raw = StairState.climbing(climb);
            assertNull(BlockMeta.payload(raw), "a stair keeps no state of its own");
            assertEquals(climb, StairState.ascending(BlockMeta.facing(raw)));
        }
        assertEquals(Facing.SOUTH, StairState.ascending(null),
                "no meta: the model as authored in Open Mason - front step at -Z - climbs south (+Z)");
    }
}
