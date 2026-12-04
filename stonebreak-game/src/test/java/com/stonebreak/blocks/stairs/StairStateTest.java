package com.stonebreak.blocks.stairs;

import com.stonebreak.blocks.BlockMeta;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.Facing;
import com.stonebreak.blocks.SboFacing;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stairs on the generic facing: placement still ascends the way the placer looks, the step profile maps back into
 * the authored model exactly as the stamp is turned, and the legacy {@code stairs:facing=} state migrates onto the
 * block meta ascending the same way.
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

    @Test
    void theLegacyFormatIsStillRead() {
        assertTrue(StairState.isStairState("stairs:facing=NORTH"));
        assertFalse(StairState.isStairState("door:state=Open;facing=NORTH"));
        assertFalse(StairState.isStairState(null));
        assertEquals(Facing.NORTH, StairState.legacyAscending("stairs:facing=NORTH"));
        assertEquals(Facing.EAST, StairState.legacyAscending("stairs:facing=EAST;half=top"), "unknown keys ignored");
        assertEquals(Facing.SOUTH, StairState.legacyAscending("stairs:facing=SIDEWAYS"));
        assertEquals(Facing.SOUTH, StairState.legacyAscending(null));
    }

    @Test
    void aSavedLegacyStairMigratesOntoBlockMetaClimbingTheSameWay() {
        World world = World.createDetached(new WorldConfiguration(), 1L);
        try {
            for (Facing climb : Facing.values()) {
                int x = 2 + climb.quarterTurns();
                world.setBlockRaw(x, 20, 3, BlockType.OAK_STAIRS);
                world.setRawBlockStateAt(x, 20, 3, "stairs:facing=" + climb.name());
            }
            world.setBlockRaw(9, 20, 3, BlockType.STONE);
            world.setRawBlockStateAt(9, 20, 3, "stairs:facing=EAST"); // not a stair: left alone

            assertEquals(4, StairState.migrate(world.getCubeAt(2, 20, 3)));
            for (Facing climb : Facing.values()) {
                int x = 2 + climb.quarterTurns();
                assertNull(world.getBlockStateAt(x, 20, 3), "the legacy payload is gone");
                assertEquals(climb, StairState.ascending(world.getBlockFacing(x, 20, 3)), "climbs " + climb);
            }
            assertEquals("stairs:facing=EAST", world.getBlockStateAt(9, 20, 3));
            assertEquals(0, StairState.migrate(world.getCubeAt(2, 20, 3)), "already migrated");
        } finally {
            world.cleanup();
        }
    }

    @Test
    void cellRotationIsTheInverseOfTheStampRotation() {
        // The stamp is turned by rotateY (x' = z, z' = -x for one quarter turn); a shape query must undo exactly
        // that, or collision drifts away from what is drawn.
        float[] probe = {0.2f, 0.9f};
        for (Facing facing : Facing.values()) {
            float[] forward = rotateCell(probe[0], probe[1], facing.quarterTurns());
            float[] back = StairShape.toModelCell(facing.quarterTurns(), forward[0], forward[1]);
            assertEquals(probe[0], back[0], EPS, "x for " + facing);
            assertEquals(probe[1], back[1], EPS, "z for " + facing);
            float[] again = StairShape.fromModelCell(facing.quarterTurns(), back[0], back[1]);
            assertEquals(forward[0], again[0], EPS, "fromModelCell inverts toModelCell for " + facing);
            assertEquals(forward[1], again[1], EPS);
        }
    }

    @Test
    void theAuthoredFacingIsTheIdentityMapping() {
        float[] mapped = StairShape.toModelCell(0, 0.25f, 0.75f);
        assertEquals(0.25f, mapped[0], EPS);
        assertEquals(0.75f, mapped[1], EPS);
    }

    /** JOML rotateY in cell space, matching StampRotator. */
    private static float[] rotateCell(float x, float z, int turns) {
        float u = x - 0.5f;
        float v = z - 0.5f;
        float[] r = switch (turns) {
            case 0 -> new float[]{u, v};
            case 1 -> new float[]{v, -u};
            case 2 -> new float[]{-u, -v};
            default -> new float[]{-v, u};
        };
        return new float[]{r[0] + 0.5f, r[1] + 0.5f};
    }
}
