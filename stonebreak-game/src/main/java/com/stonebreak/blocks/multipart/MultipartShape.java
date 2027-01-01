package com.stonebreak.blocks.multipart;

import com.stonebreak.abi.BlocksAbi;
import com.stonebreak.abi.BlocksAbi.sbg_atom;
import com.stonebreak.abi.BlocksAbi.sbg_shape;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.gameplay.MultipartData;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;

/**
 * One block type's compiled {@link MultipartData}: the neighbour tests it makes, and for every combination of their answers the collision boxes
 * it has. libstonebreak compiles it ({@code sbg_shape}, {@code stonebreak/blocks.h}); this is what Java asks of it. Drawing is the engine's: the
 * world renderer hands the same atoms and rows to the native mesher ({@code cv_shape_define}, see {@code world.voxel.CubeShapes}), so a cell's
 * mask - and with it which parts it draws - is computed from one atom order on both sides.
 *
 * <p><b>Atoms.</b> Each distinct (side, test) pair the table uses is one atom, i.e. one bit of a cell's <em>mask</em>. Rounded leaves ask
 * {@code full_cube} of all six sides: six atoms, 64 masks. Negation does not add an atom: {@code !full_cube} reads the same bit.
 *
 * <p><b>Facing.</b> The table is written in the model's own frame. A block whose model turns with a stored facing (the spiked wall) passes its
 * quarter turns, so "east" in the table is whatever the turned model's east points at.
 */
public final class MultipartShape {

    /** A block lookup around the cell being resolved, in whatever coordinates the caller uses. */
    @FunctionalInterface
    public interface Neighbours {
        BlockType at(long x, long y, long z);
    }

    private final BlockType owner;
    private final MemorySegment shape;
    private final List<MultipartData.Part> parts;
    private final MultipartData.Side[] sides;
    private final MultipartData.Test[] tests;
    /** Per atom: the ids of the blocks that carry its tag. */
    private final int[][] ids;
    private final int[] partCare;
    private final int[] partWant;
    /** Per quarter turn: the world offset each atom's side points at, {dx, dy, dz} after one another. */
    private final int[][] offsets = new int[4][];
    /** Per quarter turn, per mask: 6 floats per collision box; read when one is asked for. */
    private final float[][][] boxes = new float[4][][];

    /** @param shape a {@code sbg_shape} of the game's content, which stays */
    MultipartShape(BlockType owner, MemorySegment shape, List<MultipartData.Part> parts) {
        this.owner = owner;
        this.shape = shape;
        this.parts = parts;
        int atoms = sbg_shape.get_atom_count(shape);
        partCare = ints(sbg_shape.get_care(shape), parts.size());
        partWant = ints(sbg_shape.get_want(shape), parts.size());
        sides = new MultipartData.Side[atoms];
        tests = new MultipartData.Test[atoms];
        ids = new int[atoms][];
        MemorySegment all = sbg_shape.get_atoms(shape).reinterpret(sbg_atom.BYTES * atoms);
        for (int a = 0; a < atoms; a++) {
            long at = sbg_atom.BYTES * a;
            sides[a] = MultipartData.Side.values()[sbg_atom.get_side(all, at)];
            tests[a] = MultipartData.Test.values()[sbg_atom.get_test(all, at)];
            ids[a] = ints(sbg_atom.get_blocks(all, at), sbg_atom.get_block_count(all, at));
        }
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(12L * Math.max(1, atoms));
            for (int turns = 0; turns < 4; turns++) {
                GameLibrary.check(BlocksAbi.sbg_shape_neighbours(GameContent.handle(), shape, turns, out));
                offsets[turns] = ints(out, atoms * 3);
                boxes[turns] = new float[1 << atoms][];
            }
        }
    }

    private static int[] ints(MemorySegment from, int count) {
        return count == 0 ? new int[0] : from.reinterpret(4L * count).toArray(ValueLayout.JAVA_INT);
    }

    public BlockType owner() {
        return owner;
    }

    /** Number of atoms (distinct side + test pairs): mask bit {@code a} is atom {@code a}. */
    public int atomCount() {
        return sides.length;
    }

    /** The side atom {@code a} reads, in the table's own (unturned) frame. */
    public MultipartData.Side atomSide(int a) {
        return sides[a];
    }

    /** What atom {@code a} asks of its neighbour. */
    public MultipartData.Test atomTest(int a) {
        return tests[a];
    }

    /** For a {@link MultipartData.Test#TAG} atom, the ids of every block carrying its tag; empty otherwise. */
    public int[] atomIds(int a) {
        return ids[a].clone();
    }

    /** The table's rows, in order. */
    public List<MultipartData.Part> parts() {
        return parts;
    }

    /** Atom bits row {@code p} tests. */
    public int partCare(int p) {
        return partCare[p];
    }

    /** Values row {@code p} needs on {@link #partCare} (a row holds when {@code (mask & care) == want}). */
    public int partWant(int p) {
        return partWant[p];
    }

    /** The mask of the cell at {@code (x, y, z)}: bit {@code a} set when atom {@code a}'s test passes. */
    public int evaluate(Neighbours neighbours, long x, long y, long z) {
        return evaluate(neighbours, x, y, z, 0);
    }

    /** The mask of a cell whose model is turned {@code quarterTurns} × 90° about +Y: the table's sides are read turned with it. */
    public int evaluate(Neighbours neighbours, long x, long y, long z, int quarterTurns) {
        int[] at = offsets[Math.floorMod(quarterTurns, 4)];
        try (Scratch s = Scratch.open()) {
            MemorySegment blocks = s.bytes(4L * Math.max(1, sides.length));
            for (int a = 0; a < sides.length; a++) {
                BlockType n = neighbours.at(x + at[a * 3], y + at[a * 3 + 1], z + at[a * 3 + 2]);
                blocks.setAtIndex(ValueLayout.JAVA_INT, a, n == null ? -1 : n.getId());
            }
            return GameLibrary.check(BlocksAbi.sbg_shape_mask(GameContent.handle(), shape, blocks));
        }
    }

    /** Collision boxes for {@code mask}: 6 floats each (min xyz, max xyz, cell space). */
    public float[] boxes(int mask) {
        return boxes(mask, 0);
    }

    /** Collision boxes for {@code mask} of a cell turned {@code quarterTurns} × 90° about +Y, turned as its stamp is. Not to be changed. */
    public float[] boxes(int mask, int quarterTurns) {
        int turns = Math.floorMod(quarterTurns, 4);
        float[] known = boxes[turns][mask];
        if (known != null) return known;
        try (Scratch s = Scratch.open()) {
            MemorySegment at = s.bytes(8);
            int count = GameLibrary.check(BlocksAbi.sbg_shape_boxes(GameContent.handle(), shape, mask, turns, at));
            float[] read = count == 0 ? new float[0] : Scratch.floats(at.get(ValueLayout.ADDRESS, 0).reinterpret(24L * count), 6 * count);
            boxes[turns][mask] = read;
            return read;
        }
    }

    /** True when some neighbour combination gives this block collision boxes. */
    public boolean hasBoxes() {
        return sbg_shape.get_has_boxes(shape) != 0;
    }

    /** Every SBO state the table names, once each, in table order. */
    public List<String> partStates() {
        List<String> out = new ArrayList<>();
        for (MultipartData.Part part : parts) {
            if (!out.contains(part.state())) out.add(part.state());
        }
        return out;
    }
}
