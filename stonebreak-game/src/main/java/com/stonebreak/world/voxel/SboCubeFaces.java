package com.stonebreak.world.voxel;

import com.openmason.engine.voxel.stamp.BlockStamps;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.SboFacing;
import com.stonebreak.blocks.multipart.MultipartRegistry;

import java.util.HashMap;
import java.util.Map;

/**
 * Which blocks the world draws as cubes instead of from their models. A stamp that is a plain unit cube
 * ({@link BlockStamps#cube}) can run through the greedy mesher and the compact quads, which most terrain does; the rules
 * here are what the game adds to that.
 */
public final class SboCubeFaces {

    private enum Kind {
        /** A plain cube. */
        CUBE,
        /**
         * An opaque cube whose model also has relief (ore nuggets): its faces far from the camera, the whole model near it
         * ({@code CV_BLOCK_DETAIL}).
         */
        DETAIL_CUBE,
        /** A cube with decisions per cell: translucent blocks and snow layers. */
        PER_CELL_CUBE,
        /** Everything else that has a stamp. */
        MODEL
    }

    private final Map<BlockType, Kind> kinds = new HashMap<>();

    public SboCubeFaces(BlockStamps stamps) {
        for (BlockType type : BlockType.values()) {
            int own = stamps.find(type.getId(), null);
            if (own != BlockStamps.NONE) kinds.put(type, kindOf(stamps, type, own));
        }
    }

    private static Kind kindOf(BlockStamps stamps, BlockType type, int own) {
        int cube = stamps.cube(own);
        // A block that turns to face its placer draws its turned models: the cube path would ignore the facing.
        if (cube == 0 || SboFacing.enabled(type)) return Kind.MODEL;
        // The states of a multipart block are its parts and don't stand alone. Any other block's must all look like the
        // default model (limestone's "Base").
        boolean parts = MultipartRegistry.of(type) != null;
        if (!parts && !stamps.states(type.getId()).stream()
                .allMatch(state -> stamps.same(own, stamps.find(type.getId(), state)))) {
            return Kind.MODEL;
        }
        boolean perCell = type.isTranslucent() || type == BlockType.SNOW;
        if (cube == BlockStamps.CUBE_WITH_RELIEF) {
            return parts || perCell || type.isTransparent() ? Kind.MODEL : Kind.DETAIL_CUBE;
        }
        return perCell ? Kind.PER_CELL_CUBE : Kind.CUBE;
    }

    /** True for a unit cube the greedy mesher may take. */
    public boolean isCube(BlockType type) {
        return kinds.get(type) == Kind.CUBE || isDetailCube(type);
    }

    /** True for a cube that also draws its whole model near the camera. */
    public boolean isDetailCube(BlockType type) {
        return kinds.get(type) == Kind.DETAIL_CUBE;
    }

    /** True for a unit cube with decisions per cell (snow layers, ice). */
    public boolean isPerCellCube(BlockType type) {
        return kinds.get(type) == Kind.PER_CELL_CUBE;
    }

    /**
     * True for a block drawn from its model, whether or not it hides its neighbours. It has no cube face textures, so it
     * must never be flagged a cube.
     */
    public boolean isModel(BlockType type) {
        return kinds.get(type) == Kind.MODEL;
    }
}
