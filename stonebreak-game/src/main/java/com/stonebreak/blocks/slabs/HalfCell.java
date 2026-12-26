package com.stonebreak.blocks.slabs;

import com.openmason.engine.model.Facing;
import com.stonebreak.blocks.BlockMeta;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.registry.BlockRegistry;
import com.stonebreak.world.World;

/**
 * What the two halves of a cell hold: slabs, which share it one above the other, or walls, which share it side by
 * side along the axis they face. {@code low} is the half toward the axis' negative end (bottom, west, north),
 * {@code high} the other; {@code null} is an empty half. The two need not be of the same kind of material, but
 * a slab and a wall never share a cell, and a corner wall leaves no half to share.
 *
 * <p>The cell's block is the low one, and its block state names the high one ({@code top=<object id>} for slabs,
 * {@code other=<object id>} for walls), so a full cell is saved and sent to clients as every other block state is.
 * A lone slab or wall is the cell's block: a slab in the upper half has the state {@link #UPPER_ONLY}, a wall its
 * ordinary facing. The block is named by its object id, never its number, which may differ between versions; a name
 * that is no slab or wall any more reads as an empty half.
 */
public record HalfCell(Axis axis, BlockType low, BlockType high) {

    /** The axis the halves lie along; the order is that of the ray's face ids ({@code RayHit}). */
    public enum Axis { X, Y, Z }

    /** The state of a cell whose only slab lies in its upper half. */
    public static final String UPPER_ONLY = "half=top";
    private static final String TOP_KEY = "top=";
    private static final String OTHER_KEY = "other=";
    /** Where the halves meet. */
    public static final float MIDDLE = 0.5f;

    /** Two slabs, the lower one first. */
    public static HalfCell slabs(BlockType lower, BlockType upper) {
        return new HalfCell(Axis.Y, lower, upper);
    }

    /** What a cell holding {@code block} with the raw {@code state} has in its halves; null when it is no slab or wall. */
    public static HalfCell of(BlockType block, String state) {
        if (block == null || !block.fillsHalf()) {
            return null;
        }
        String payload = BlockMeta.payload(state);
        if (block.isSlab()) {
            return UPPER_ONLY.equals(payload) ? slabs(null, block) : slabs(block, named(payload, TOP_KEY, block));
        }
        Facing facing = BlockMeta.facing(state);
        if (facing == null) {
            facing = BlockMeta.AUTHORED_FRONT;
        }
        // A wall stands in the half its front faces away from.
        Axis axis = facing.dx() != 0 ? Axis.X : Axis.Z;
        BlockType other = named(payload, OTHER_KEY, block); // the cell's block is the low one whenever there are two
        return other != null || facing.dx() + facing.dz() > 0
                ? new HalfCell(axis, block, other) : new HalfCell(axis, null, block);
    }

    private static BlockType named(String payload, String key, BlockType beside) {
        BlockType block = payload != null && payload.startsWith(key)
                ? BlockType.getByObjectId(payload.substring(key.length())) : null;
        return block != null && sharesWith(beside, block) ? block : null;
    }

    private static boolean sharesWith(BlockType a, BlockType b) {
        return a.fillsHalf() && b.fillsHalf() && a.isSlab() == b.isSlab();
    }

    /** The halves of a world cell; null when it holds no slab or wall. */
    public static HalfCell at(World world, long x, long y, long z) {
        BlockType block = world.getBlockAt(x, y, z);
        return block == null || !block.fillsHalf() ? null : of(block, world.getRawBlockStateAt(x, y, z));
    }

    /** The block at a world point: that of the half the point is in, any other cell's own block. */
    public static BlockType blockAt(World world, double x, double y, double z) {
        long cellX = (long) Math.floor(x), cellY = (long) Math.floor(y), cellZ = (long) Math.floor(z);
        HalfCell cell = at(world, cellX, cellY, cellZ);
        if (cell == null) {
            return world.getBlockAt(cellX, cellY, cellZ);
        }
        double along = switch (cell.axis) {
            case X -> x - cellX;
            case Y -> y - cellY;
            case Z -> z - cellZ;
        };
        return cell.nearest(along >= MIDDLE);
    }

    public boolean isEmpty() {
        return low == null && high == null;
    }

    /** True when both halves are filled: the cell is a whole block. */
    public boolean isFull() {
        return low != null && high != null;
    }

    /** The block in the asked half, or the cell's only one when that half is empty. */
    public BlockType nearest(boolean highHalf) {
        return (highHalf && high != null) || low == null ? high : low;
    }

    /** This cell with {@code block} in its empty half; null when it has none or {@code block} does not go with it. */
    public HalfCell filledBy(BlockType block) {
        if (isFull() || isEmpty() || !sharesWith(nearest(false), block)) {
            return null;
        }
        return low == null ? new HalfCell(axis, block, high) : new HalfCell(axis, low, block);
    }

    /**
     * What a break aimed at one half leaves: two of the same kind come off together, of two different ones only the
     * one aimed at. A lone one breaks whichever half is asked for.
     */
    public HalfCell broken(boolean highHalf) {
        if (breaksWhole()) {
            return new HalfCell(axis, null, null);
        }
        return new HalfCell(axis, highHalf ? low : null, highHalf ? null : high);
    }

    /** True when any break empties the whole cell. */
    public boolean breaksWhole() {
        return !isFull() || low == high;
    }

    /** The box a break aimed at one half takes away, in cell space (min x/y/z, max x/y/z). */
    public float[] breakBox(boolean highHalf) {
        return breaksWhole() ? box() : new HalfCell(axis, highHalf ? null : low, highHalf ? high : null).box();
    }

    /** The space the filled halves take, in cell space (min x/y/z, max x/y/z). */
    public float[] box() {
        float[] box = {0f, 0f, 0f, 1f, 1f, 1f};
        if (low == null) {
            box[axis.ordinal()] = MIDDLE;
        }
        if (high == null) {
            box[axis.ordinal() + 3] = MIDDLE;
        }
        return box;
    }

    /** The block the cell stores. */
    public BlockType block() {
        return isEmpty() ? BlockType.AIR : low != null ? low : high;
    }

    /** The raw state the cell stores with {@link #block()}; null for none. */
    public String state() {
        if (isEmpty()) {
            return null;
        }
        if (axis == Axis.Y) {
            return low == null ? UPPER_ONLY : high == null ? null : TOP_KEY + objectId(high);
        }
        Facing facing = axis == Axis.X ? (low == null ? Facing.WEST : Facing.EAST)
                : (low == null ? Facing.NORTH : Facing.SOUTH);
        return BlockMeta.withFacing(isFull() ? OTHER_KEY + objectId(high) : null, facing);
    }

    private static String objectId(BlockType block) {
        return BlockRegistry.getInstance().getById(block.getId()).orElseThrow().objectId();
    }

    /** Writes the cell into {@code world}, without sending it as a player's edit. False when it is not loaded. */
    public boolean write(World world, int x, int y, int z) {
        if (!world.setBlockAt(x, y, z, block(), false)) {
            return false;
        }
        if (!isEmpty()) {
            world.setRawBlockStateAt(x, y, z, state());
        }
        return true;
    }
}
