package com.stonebreak.blocks.stairs;

import com.stonebreak.abi.BlocksAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.GameContent;
import com.openmason.engine.voxel.stamp.BlockStamps;
import com.stonebreak.blocks.BlockType;

import java.lang.foreign.MemorySegment;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Model-derived step profile of a stair, slab or wall block ({@link BlockType#collidesByModel()}), as a
 * height field over the cell footprint.
 *
 * <p>Nothing here is hardcoded to a particular asset: the profile is every
 * upward-facing surface of the block's SBO model, the same ones the world
 * draws facing up ({@link BlockStamps#steps}). Re-export the asset with four steps instead of
 * three and collision, ground height and targeting all follow.
 *
 * <p>Queries are in <em>cell space</em>: both horizontal coordinates in {@code [0,1]} relative to the block's min corner, and the returned
 * height is the surface's distance above the cell floor, also in {@code [0,1]}. libstonebreak measures the model and turns the query
 * ({@code sbg_block_step_*}); a block whose model cannot be read is a full cube there, solid and just not climbable.
 */
public final class StairShape {

    private static final Map<BlockType, StairShape> CACHE = new ConcurrentHashMap<>();

    private static final int MOST_BOXES = 256;
    private final int block;

    private StairShape(BlockType type) {
        block = type.getId();
    }

    /** The profile of a stair, slab or wall block type. Never null. */
    public static StairShape of(BlockType type) {
        return CACHE.computeIfAbsent(type, StairShape::new);
    }

    /**
     * Height of the step directly under a point of the cell floor, or 0 where
     * the stair leaves the cell open.
     *
     * @param facing the placed stair's facing
     * @param cellX  X within the cell, {@code [0,1]}
     * @param cellZ  Z within the cell, {@code [0,1]}
     */
    public float heightAt(com.openmason.engine.model.Facing facing, float cellX, float cellZ) {
        return maxHeightIn(facing, cellX, cellZ, cellX, cellZ);
    }

    /**
     * Highest step overlapping an axis-aligned footprint of the cell floor —
     * what a body standing on (or walking into) the stair actually rests on.
     * The rectangle is clamped to the cell, so callers can pass a player AABB
     * that spills into neighbouring cells.
     *
     * @param facing the placed stair's facing
     * @return height above the cell floor in {@code [0,1]}, 0 when nothing overlaps
     */
    public float maxHeightIn(com.openmason.engine.model.Facing facing,
                             float minCellX, float minCellZ, float maxCellX, float maxCellZ) {
        return BlocksAbi.sbg_block_step_height(GameContent.handle(), block, turns(facing), minCellX, minCellZ, maxCellX, maxCellZ);
    }

    /**
     * The stair's steps as solid boxes in cell space ({@code [0,1]}, 6 floats each: min x/y/z, max
     * x/y/z) for a placed facing — each step plate from the cell floor up to its top. Physics
     * collides with these, so a body meets exactly the treads {@link #maxHeightIn} describes.
     */
    public List<float[]> cellBoxes(com.openmason.engine.model.Facing facing) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(24L * MOST_BOXES);
            int count = GameLibrary.check(BlocksAbi.sbg_block_step_boxes(GameContent.handle(), block, turns(facing), out, MOST_BOXES));
            if (count > MOST_BOXES) {
                out = s.bytes(24L * count);
                count = GameLibrary.check(BlocksAbi.sbg_block_step_boxes(GameContent.handle(), block, turns(facing), out, count));
            }
            return Scratch.boxes(out, count);
        }
    }

    private static int turns(com.openmason.engine.model.Facing facing) {
        return facing == null ? 0 : facing.quarterTurns();
    }
}
