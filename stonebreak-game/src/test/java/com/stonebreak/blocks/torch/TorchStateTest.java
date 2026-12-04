package com.stonebreak.blocks.torch;

import com.openmason.engine.model.Facing;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Torch state string round-trip, placement-face rules, and the facing→yaw
 * convention: the facing is the torch's front (the one block {@link Facing}); the
 * authored Side pose (front -Z) hangs off the +Z wall, and spinning it by the
 * facing's yaw about the cell centre must land it on the wall behind its front.
 */
class TorchStateTest {

    @Test
    void parseRoundTrip() {
        TorchState s = TorchState.side(Facing.EAST);
        assertEquals("torch:state=Side;facing=EAST", s.toStateString());
        TorchState parsed = TorchState.parse(s.toStateString());
        assertTrue(parsed.isSide());
        assertEquals(Facing.EAST, parsed.facing());
        assertEquals("torch:state=Ground;facing=NORTH", TorchState.ground().toStateString());
    }

    @Test
    void parseIsTolerant() {
        for (String raw : new String[]{null, "", "door:state=Open", "torch:", "torch:bogus", "torch:state="}) {
            TorchState s = TorchState.parse(raw);
            assertFalse(s.isSide(), "raw=" + raw);
            assertEquals(Facing.NORTH, s.facing());
        }
        // A ground torch never carries a facing, whatever the string says.
        assertEquals(Facing.NORTH, TorchState.parse("torch:state=Ground;facing=WEST").facing());
        // Unknown keys are ignored; case-insensitive values.
        TorchState s = TorchState.parse("torch:state=side;facing=south;foo=bar");
        assertTrue(s.isSide());
        assertEquals(Facing.SOUTH, s.facing());
    }

    @Test
    void placementFaceRules() {
        assertFalse(TorchState.forPlacementNormal(0, 1, 0).isSide(), "top face → ground torch");
        assertNull(TorchState.forPlacementNormal(0, -1, 0), "underside refused");
        // Side faces: the torch faces out along the face normal.
        assertEquals(Facing.SOUTH, TorchState.forPlacementNormal(0, 0, 1).facing());
        assertEquals(Facing.NORTH, TorchState.forPlacementNormal(0, 0, -1).facing());
        assertEquals(Facing.EAST, TorchState.forPlacementNormal(1, 0, 0).facing());
        assertEquals(Facing.WEST, TorchState.forPlacementNormal(-1, 0, 0).facing());
    }

    @Test
    void supportOffsetsPointAtTheHoldingBlock() {
        TorchState ground = TorchState.ground();
        assertEquals(0, ground.supportDx());
        assertEquals(-1, ground.supportDy());
        assertEquals(0, ground.supportDz());
        TorchState west = TorchState.side(Facing.EAST); // faces east: its wall is the block to the west
        assertEquals(-1, west.supportDx());
        assertEquals(0, west.supportDy());
        assertEquals(0, west.supportDz());
    }

    @Test
    void yawRotatesTheAuthoredBaseOntoTheNamedWall() {
        // The authored Side model (front -Z, the model standard) hangs off the +Z wall: its base sits at z = +0.44.
        Vector3f base = new Vector3f(0f, 0.16f, 0.44f);
        for (Facing f : Facing.values()) {
            TorchState s = TorchState.side(f);
            Vector3f world = new Matrix4f()
                    .translate(10.5f, 5f, 20.5f)
                    .rotateY((float) Math.toRadians(s.yawDegrees()))
                    .transformPosition(new Vector3f(base));
            // The base must be ~0.44 toward the wall block (behind the front) from the cell centre.
            float dx = world.x - 10.5f;
            float dz = world.z - 20.5f;
            assertEquals(-f.dx() * 0.44f, dx, 1e-4f, f.name());
            assertEquals(-f.dz() * 0.44f, dz, 1e-4f, f.name());
            // And lie inside the targeting box for that facing.
            float[] box = s.worldAabb(10, 5, 20);
            assertTrue(world.x >= box[0] && world.x <= box[3], f + " x in box");
            assertTrue(world.z >= box[2] && world.z <= box[5], f + " z in box");
            assertTrue(world.y >= box[1] && world.y <= box[4], f + " y in box");
        }
    }

    @Test
    void emberSitsOffTheWallItHangsFrom() {
        Vector3f out = new Vector3f();
        TorchState.side(Facing.WEST).emberPosition(0, 0, 0, out);
        assertTrue(out.x > 0.5f, "a torch facing west hangs on the +X wall; its ember sits on that side");
        TorchState.ground().emberPosition(0, 0, 0, out);
        assertEquals(0.5f, out.x, 1e-6f);
        assertEquals(0.5f, out.z, 1e-6f);
        assertTrue(out.y > 0.5f && out.y < 0.7f, "ground ember at the stick's head");
    }
}
