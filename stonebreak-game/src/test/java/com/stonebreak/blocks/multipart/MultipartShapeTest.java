package com.stonebreak.blocks.multipart;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.gameplay.MultipartData;
import com.stonebreak.gameplay.MultipartData.Box;
import com.stonebreak.gameplay.MultipartData.Condition;
import com.stonebreak.gameplay.MultipartData.Part;
import com.stonebreak.gameplay.MultipartData.Side;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A synthetic fence-like table: every test kind, negation, and collision boxes. */
class MultipartShapeTest {

    private static final String FENCE_TAG = "test:fence_connectable";
    private static final Box POST = new Box(0.375f, 0f, 0.375f, 0.625f, 1.5f, 0.625f);
    private static final Box ARM_NORTH = new Box(0.4375f, 0f, 0f, 0.5625f, 1.5f, 0.375f);

    private static MultipartShape fence() {
        MultipartData data = new MultipartData(List.of(
                new Part("Post", Map.of(), List.of(POST)),
                new Part("ArmNorth", Map.of(Side.NORTH, Condition.parse("tag:" + FENCE_TAG)), List.of(ARM_NORTH)),
                new Part("ArmEast", Map.of(Side.EAST, Condition.parse("same")), List.of()),
                new Part("Cap", Map.of(Side.UP, Condition.parse("!full_cube")), List.of())));
        return new MultipartShape(BlockType.LEAVES, data, t -> t == BlockType.STONE,
                t -> t == BlockType.WOOD ? List.of(FENCE_TAG) : List.of());
    }

    /** Neighbours: the cell sits at the origin; anything not listed is air. */
    private static MultipartShape.Neighbours around(BlockType north, BlockType east, BlockType up) {
        return (x, y, z) -> {
            if (x == 0 && y == 0 && z == -1) return north;
            if (x == 1 && y == 0 && z == 0) return east;
            if (x == 0 && y == 1 && z == 0) return up;
            return BlockType.AIR;
        };
    }

    /** The distinct part states whose rows hold for {@code mask} (what the native mesher draws), in table order. */
    private static List<String> drawn(MultipartShape shape, int mask) {
        List<String> out = new ArrayList<>();
        for (int p = 0; p < shape.parts().size(); p++) {
            String state = shape.parts().get(p).state();
            if ((mask & shape.partCare(p)) == shape.partWant(p) && !out.contains(state)) out.add(state);
        }
        return out;
    }

    @Test
    void eachDistinctTestIsOneBitAndNegationSharesIt() {
        assertEquals(8, fence().maskCount(), "tag north, same east, full_cube up");
    }

    @Test
    void partsDrawWhenEveryConditionHolds() {
        MultipartShape shape = fence();
        int all = shape.evaluate(around(BlockType.WOOD, BlockType.LEAVES, BlockType.AIR), 0, 0, 0);
        assertEquals(List.of("Post", "ArmNorth", "ArmEast", "Cap"), drawn(shape, all));

        int none = shape.evaluate(around(BlockType.STONE, BlockType.WOOD, BlockType.STONE), 0, 0, 0);
        assertEquals(List.of("Post"), drawn(shape, none), "stone isn't tagged, wood isn't the same, stone is full");
    }

    @Test
    void boxesFollowTheDrawnParts() {
        MultipartShape shape = fence();
        assertTrue(shape.hasBoxes());
        int lone = shape.evaluate(around(BlockType.AIR, BlockType.AIR, BlockType.AIR), 0, 0, 0);
        assertArrayEquals(new float[]{0.375f, 0f, 0.375f, 0.625f, 1.5f, 0.625f}, shape.boxes(lone));
        int joined = shape.evaluate(around(BlockType.WOOD, BlockType.AIR, BlockType.AIR), 0, 0, 0);
        assertEquals(12, shape.boxes(joined).length, "post + north arm");
    }

    @Test
    void boxesTurnWithTheStampAboutTheCellCentre() {
        MultipartShape shape = fence();
        int joined = shape.evaluate(around(BlockType.WOOD, BlockType.AIR, BlockType.AIR), 0, 0, 0);
        float[] arm = {0.4375f, 0f, 0f, 0.5625f, 1.5f, 0.375f}; // the north arm, unturned
        float[] turned = java.util.Arrays.copyOfRange(shape.boxes(joined, 1), 6, 12);
        // One turn takes +Z (south) to +X (east), so north (-Z) goes to west (-X).
        assertArrayEquals(new float[]{0f, 0f, 0.4375f, 0.375f, 1.5f, 0.5625f}, turned, 1e-6f);
        assertArrayEquals(new float[]{0.4375f, 0f, 0.625f, 0.5625f, 1.5f, 1f},
                java.util.Arrays.copyOfRange(shape.boxes(joined, 2), 6, 12), 1e-6f, "north goes south");
        assertArrayEquals(new float[]{0.625f, 0f, 0.4375f, 1f, 1.5f, 0.5625f},
                java.util.Arrays.copyOfRange(shape.boxes(joined, 3), 6, 12), 1e-6f, "north goes east");
        assertArrayEquals(arm, java.util.Arrays.copyOfRange(shape.boxes(joined, 4), 6, 12), "four turns is none");
        assertArrayEquals(shape.boxes(joined), shape.boxes(joined, 0));
    }

    @Test
    void atomsExposeWhatTheNativeShapeIsBuiltFrom() {
        MultipartShape shape = fence();
        assertEquals(List.of("Post", "ArmNorth", "ArmEast", "Cap"), shape.partStates());
        assertEquals(3, shape.atomCount());
        assertEquals(Side.NORTH, shape.atomSide(0));
        assertEquals(MultipartData.Test.TAG, shape.atomTest(0));
        assertArrayEquals(new int[]{BlockType.WOOD.getId()}, shape.atomIds(0), "the blocks carrying the tag");
        assertEquals(MultipartData.Test.SAME, shape.atomTest(1));
        assertEquals(0, shape.atomIds(1).length);
        assertEquals(Side.UP, shape.atomSide(2));
        assertEquals(0, shape.partCare(0), "the post is unconditional");
        assertEquals(0b100, shape.partCare(3));
        assertEquals(0, shape.partWant(3), "!full_cube wants the bit clear");
    }

    @Test
    void tooManyTestsAreRefused() {
        List<Part> parts = new ArrayList<>();
        for (int i = 0; i <= MultipartData.MAX_ATOMS; i++) {
            parts.add(new Part("P" + i, Map.of(Side.values()[i % 6], Condition.parse("tag:t" + i)), List.of()));
        }
        assertThrows(IllegalArgumentException.class, () -> new MultipartShape(BlockType.LEAVES,
                new MultipartData(parts), t -> false, t -> List.of()));
    }
}
