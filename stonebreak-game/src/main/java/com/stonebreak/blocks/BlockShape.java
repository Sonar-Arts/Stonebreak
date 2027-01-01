package com.stonebreak.blocks;

import com.stonebreak.abi.BlocksAbi;
import com.stonebreak.assets.GameContent;
import com.stonebreak.world.World;

/**
 * How tall a block actually is where something stands on it — the one rule every system that
 * cares about standing, stepping or fitting must agree on.
 *
 * <p>Three of them used to answer it separately (player collision, entity collision, placement
 * validation), and they had already drifted: one knew about stairs, one did not. Navigation needs
 * the same answer as collision or mobs plan routes their own physics refuses to walk, so the rule
 * lives in libstonebreak once ({@code sbg_cell_height}).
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
        if (!block.isShaped()) {
            return block.getCollisionHeight();
        }
        return WorldCells.of(world).lend(cells -> BlocksAbi.sbg_cell_height(GameContent.handle(), cells, x, y, z, minX, minZ, maxX, maxZ));
    }
}
