package com.stonebreak.blocks;

import com.openmason.engine.voxel.IVoxelWorld;
import com.stonebreak.blocks.slabs.HalfCell;
import com.stonebreak.blocks.stairs.StairShape;
import com.stonebreak.world.World;

/**
 * How tall a block actually is where something stands on it — the one rule every system that
 * cares about standing, stepping or fitting must agree on.
 *
 * <p>Three of them used to answer it separately (player collision, entity collision, placement
 * validation), and they had already drifted: one knew about stairs, one did not. Navigation needs
 * the same answer as collision or mobs plan routes their own physics refuses to walk, so the rule
 * lives here once.
 *
 * <p>Shaped blocks are answered over an XZ footprint: a stair reports the tallest step the
 * footprint overlaps, which is what makes a body rest on the tread it is really on, and what lets
 * a leading-edge query drive the step-up rule one tread at a time.
 */
public final class BlockShape {

    private BlockShape() {
        throw new UnsupportedOperationException("Utility class");
    }

    /** Collision height of a whole cell — the footprint-free form, for full-cell questions. */
    public static float collisionHeight(World world, long x, long y, long z) {
        return collisionHeight(world, x, y, z, x, z, x + 1.0, z + 1.0);
    }

    /**
     * Collision height of the cell under a world-space XZ footprint, in blocks above the cell
     * floor. Snow answers with its layer height, stairs, slabs and walls with the tallest step the footprint
     * overlaps, everything else with a full block or nothing. A null block (out of bounds —
     * the {@link IVoxelWorld#getBlockAt} contract) answers nothing: passable, never ground.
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
            return boxHeight(HalfCell.at(world, x, y, z).box(),
                    (float) (minX - x), (float) (minZ - z), (float) (maxX - x), (float) (maxZ - z));
        }
        if (block.collidesByModel()) {
            return StairShape.stepHeight(world, x, y, z, block, minX, minZ, maxX, maxZ);
        }
        com.stonebreak.blocks.multipart.MultipartShape shape =
                com.stonebreak.blocks.multipart.MultipartRegistry.of(block);
        if (shape != null && shape.hasBoxes()) {
            // A shape that turns with a stored facing (the spiked wall) reads its sides and boxes
            // turned with it, exactly as its stamp is drawn.
            int turns = BlockFacing.isOrientable(block)
                    ? BlockFacing.quarterTurns(block, world.getRawBlockStateAt(x, y, z)) : 0;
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
    static float boxHeight(float[] boxes, float minX, float minZ, float maxX, float maxZ) {
        float top = 0f;
        for (int b = 0; b < boxes.length; b += 6) {
            if (boxes[b] < maxX && boxes[b + 3] > minX && boxes[b + 2] < maxZ && boxes[b + 5] > minZ) {
                top = Math.max(top, boxes[b + 4]);
            }
        }
        return top;
    }
}
