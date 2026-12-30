package com.stonebreak.blocks.slabs;

import com.openmason.engine.voxel.stamp.BlockStamps;
import com.stonebreak.blocks.BlockRenderState;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.slabs.HalfCell.Axis;

import java.util.Collection;
import java.util.List;

/**
 * The stamps of full {@link HalfCell}s — every pair of slabs, every pair of walls along either axis — and of a slab
 * alone in the upper half, made from the blocks' own models and registered under the state the cell stores.
 */
public final class HalfStamps {

    private HalfStamps() {
    }

    public static void registerAll(BlockStamps stamps, Collection<BlockType> types) {
        List<BlockType> halves = types.stream()
                .filter(t -> t.fillsHalf() && stamps.find(t.getId(), null) != BlockStamps.NONE).toList();
        List<BlockType> slabs = halves.stream().filter(BlockType::isSlab).toList();
        for (BlockType upper : slabs) {
            int raised = stamps.otherHalf(own(stamps, upper), BlockStamps.TOP); // a slab's model is the lower half
            put(stamps, HalfCell.slabs(null, upper), raised);
            for (BlockType lower : slabs) {
                put(stamps, HalfCell.slabs(lower, upper), stamps.joined(own(stamps, lower), raised));
            }
        }
        List<BlockType> walls = halves.stream().filter(t -> !t.isSlab()).toList();
        for (BlockType low : walls) {
            int north = stamps.otherHalf(own(stamps, low), BlockStamps.NORTH); // a wall's model is the south half
            for (BlockType high : walls) {
                int pair = stamps.joined(own(stamps, high), north);
                put(stamps, new HalfCell(Axis.Z, low, high), pair);
                // One quarter turn takes south to east. Two of one kind stay as the whole block, which never turns.
                put(stamps, new HalfCell(Axis.X, low, high), low == high ? pair : stamps.turned(pair, 1));
            }
        }
    }

    private static int own(BlockStamps stamps, BlockType type) {
        return stamps.find(type.getId(), null);
    }

    private static void put(BlockStamps stamps, HalfCell cell, int stamp) {
        stamps.put(cell.block().getId(), BlockRenderState.meshVariantKey(cell.state()), stamp);
    }
}
