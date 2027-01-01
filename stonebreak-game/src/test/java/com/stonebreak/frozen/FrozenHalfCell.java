package com.stonebreak.frozen;


import com.openmason.engine.model.Facing;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.registry.BlockRegistry;
import com.stonebreak.world.World;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public record FrozenHalfCell(Axis axis, BlockType low, BlockType high) {

    /** The axis the halves lie along; the order is that of the ray's face ids ({@code RayHit}). */
    public enum Axis { X, Y, Z }

    /** The state of a cell whose only slab lies in its upper half. */
    public static final String UPPER_ONLY = "half=top";
    private static final String TOP_KEY = "top=";
    private static final String OTHER_KEY = "other=";
    /** Where the halves meet. */
    public static final float MIDDLE = 0.5f;

    /** Two slabs, the lower one first. */
    public static FrozenHalfCell slabs(BlockType lower, BlockType upper) {
        return new FrozenHalfCell(Axis.Y, lower, upper);
    }

    /** What a cell holding {@code block} with the raw {@code state} has in its halves; null when it is no slab or wall. */
    public static FrozenHalfCell of(BlockType block, String state) {
        if (block == null || !block.fillsHalf()) {
            return null;
        }
        String payload = FrozenBlockMeta.payload(state);
        if (block.isSlab()) {
            return UPPER_ONLY.equals(payload) ? slabs(null, block) : slabs(block, named(payload, TOP_KEY, block));
        }
        Facing facing = FrozenBlockMeta.facing(state);
        if (facing == null) {
            facing = FrozenBlockMeta.AUTHORED_FRONT;
        }
        // A wall stands in the half its front faces away from.
        Axis axis = facing.dx() != 0 ? Axis.X : Axis.Z;
        BlockType other = named(payload, OTHER_KEY, block); // the cell's block is the low one whenever there are two
        return other != null || facing.dx() + facing.dz() > 0
                ? new FrozenHalfCell(axis, block, other) : new FrozenHalfCell(axis, null, block);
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
    public static FrozenHalfCell at(World world, long x, long y, long z) {
        BlockType block = world.getBlockAt(x, y, z);
        return block == null || !block.fillsHalf() ? null : of(block, world.getRawBlockStateAt(x, y, z));
    }

    /** The block at a world point: that of the half the point is in, any other cell's own block. */
    public static BlockType blockAt(World world, double x, double y, double z) {
        long cellX = (long) Math.floor(x), cellY = (long) Math.floor(y), cellZ = (long) Math.floor(z);
        FrozenHalfCell cell = at(world, cellX, cellY, cellZ);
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
    public FrozenHalfCell filledBy(BlockType block) {
        if (isFull() || isEmpty() || !sharesWith(nearest(false), block)) {
            return null;
        }
        return low == null ? new FrozenHalfCell(axis, block, high) : new FrozenHalfCell(axis, low, block);
    }

    /**
     * What a break aimed at one half leaves: two of the same kind come off together, of two different ones only the
     * one aimed at. A lone one breaks whichever half is asked for.
     */
    public FrozenHalfCell broken(boolean highHalf) {
        if (breaksWhole()) {
            return new FrozenHalfCell(axis, null, null);
        }
        return new FrozenHalfCell(axis, highHalf ? low : null, highHalf ? null : high);
    }

    /** True when any break empties the whole cell. */
    public boolean breaksWhole() {
        return !isFull() || low == high;
    }

    /** The box a break aimed at one half takes away, in cell space (min x/y/z, max x/y/z). */
    public float[] breakBox(boolean highHalf) {
        return breaksWhole() ? box() : new FrozenHalfCell(axis, highHalf ? null : low, highHalf ? high : null).box();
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
        return FrozenBlockMeta.withFacing(isFull() ? OTHER_KEY + objectId(high) : null, facing);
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
