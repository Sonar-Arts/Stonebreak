package com.stonebreak.frozen;

import com.stonebreak.blocks.BlockType;

import com.stonebreak.world.World;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public final class FrozenBlockShape {

    private FrozenBlockShape() {
        throw new UnsupportedOperationException("Utility class");
    }

    /** Collision height of a whole cell — the footprint-free form, for full-cell questions. */
    public static float collisionHeight(World world, long x, long y, long z) {
        return collisionHeight(world, x, y, z, x, z, x + 1.0, z + 1.0);
    }

    /**
     * Collision height of the cell under a world-space XZ footprint, in blocks above the cell
     * floor. Snow answers with its layer height, stairs, slabs and walls with the tallest step the footprint
     * overlaps, everything else with a full block or nothing. A null block (out of
     * bounds) answers nothing: passable, never ground.
     *
     * <p>Animated blocks (doors) are deliberately <b>not</b> special-cased here: whether their
     * cell collides is the caller's policy, because only a caller that also resolves against the
     * posed model AABB can afford to answer "not solid".
     */
    public static float collisionHeight(World world, long x, long y, long z,
                                        double minX, double minZ, double maxX, double maxZ) {
        BlockType block = world.getBlockAt(x, y, z);
        if (block == null) {
            return 0f;
        }
        if (block == BlockType.SNOW) {
            return world.getSnowHeight(x, y, z);
        }
        if (block.fillsHalf()) {
            return boxHeight(FrozenHalfCell.at(world, x, y, z).box(),
                    (float) (minX - x), (float) (minZ - z), (float) (maxX - x), (float) (maxZ - z));
        }
        if (block.collidesByModel()) {
            return FrozenStairShape.stepHeight(world, x, y, z, block, minX, minZ, maxX, maxZ);
        }
        FrozenMultipartShape shape =
                FrozenMultipartRegistry.of(block);
        if (shape != null && shape.hasBoxes()) {
            // A shape that turns with a stored facing (the spiked wall) reads its sides and boxes
            // turned with it, exactly as its stamp is drawn.
            int turns = FrozenBlockFacing.isOrientable(block)
                    ? FrozenBlockFacing.quarterTurns(block, world.getRawBlockStateAt(x, y, z)) : 0;
            return boxHeight(shape.boxes(shape.evaluate(world::getBlockAt, x, y, z, turns), turns),
                    (float) (minX - x), (float) (minZ - z), (float) (maxX - x), (float) (maxZ - z));
        }
        return block.getCollisionHeight();
    }

    /**
     * The tallest top among the boxes (6 floats each, cell space) whose XZ extent overlaps the
     * cell-local footprint; 0 when none does. A neighbour-shaped block with no boxes for its
     * current neighbours (a lone fence post's missing arms) is answered by its post alone.
     */
    public static float boxHeight(float[] boxes, float minX, float minZ, float maxX, float maxZ) {
        float top = 0f;
        for (int b = 0; b < boxes.length; b += 6) {
            if (boxes[b] < maxX && boxes[b + 3] > minX && boxes[b + 2] < maxZ && boxes[b + 5] > minZ) {
                top = Math.max(top, boxes[b + 4]);
            }
        }
        return top;
    }
}
