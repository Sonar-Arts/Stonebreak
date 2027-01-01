package com.stonebreak.blocks.slabs;

import com.stonebreak.abi.BlocksAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.BlocksAbi.sbg_half;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.world.World;

import java.lang.foreign.MemorySegment;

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
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(sbg_half.BYTES);
            return BlocksAbi.sbg_half_of(GameContent.handle(), block.getId(), s.of(state), out) == 0 ? null : of(out);
        }
    }

    /** What a {@code sbg_half} says. */
    static HalfCell of(MemorySegment half) {
        return new HalfCell(Axis.values()[sbg_half.get_axis(half)], block(sbg_half.get_low(half)), block(sbg_half.get_high(half)));
    }

    private static BlockType block(int id) {
        return id == 0 ? null : BlockType.getById(id);
    }

    /** A {@code sbg_half}. */
    MemorySegment in(Scratch s) {
        return s.ints(axis.ordinal(), low == null ? 0 : low.getId(), high == null ? 0 : high.getId());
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
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(sbg_half.BYTES);
            return BlocksAbi.sbg_half_filled(GameContent.handle(), in(s), block.getId(), out) == 0 ? null : of(out);
        }
    }

    /**
     * What a break aimed at one half leaves: two of the same kind come off together, of two different ones only the
     * one aimed at. A lone one breaks whichever half is asked for.
     */
    public HalfCell broken(boolean highHalf) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(sbg_half.BYTES);
            BlocksAbi.sbg_half_broken(in(s), highHalf ? 1 : 0, out);
            return of(out);
        }
    }

    /** True when any break empties the whole cell. */
    public boolean breaksWhole() {
        return !isFull() || low == high;
    }

    /** The box a break aimed at one half takes away, in cell space (min x/y/z, max x/y/z). */
    public float[] breakBox(boolean highHalf) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(24);
            BlocksAbi.sbg_half_break_box(in(s), highHalf ? 1 : 0, out);
            return Scratch.floats(out, 6);
        }
    }

    /** The space the filled halves take, in cell space (min x/y/z, max x/y/z). */
    public float[] box() {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(24);
            BlocksAbi.sbg_half_box(in(s), out);
            return Scratch.floats(out, 6);
        }
    }

    /** The block the cell stores. */
    public BlockType block() {
        return isEmpty() ? BlockType.AIR : low != null ? low : high;
    }

    /** The raw state the cell stores with {@link #block()}; null for none. */
    public String state() {
        try (Scratch s = Scratch.open()) {
            MemorySegment half = in(s);
            return s.text((out, cap) -> BlocksAbi.sbg_half_state(GameContent.handle(), half, out, cap));
        }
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
