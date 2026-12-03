package com.stonebreak.world.voxel;

import com.openmason.engine.voxel.world.CubeWorld;
import com.stonebreak.blocks.BlockFacing;
import com.stonebreak.blocks.BlockRenderState;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.multipart.MultipartShape;
import com.stonebreak.blocks.stairs.StairState;
import com.stonebreak.gameplay.MultipartData;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;

/**
 * The SBO {@code multipart} tables as native neighbour shapes ({@code cv_shape_define} /
 * {@code cv_block_shape_bind}): the engine's mesher resolves each cell's neighbours and draws the merged
 * part models, so nothing here runs per cell.
 *
 * <p>The atoms and rows are {@link MultipartShape}'s own, in its order, so a cell's native mask is the mask
 * collision ({@code BlockShape}) computes. Tests map {@code full_cube} to {@code CV_SHAPE_TEST_CUBE},
 * {@code same} to {@code SAME}, {@code tag:<id>} to {@code IDS} over the blocks carrying the tag.
 *
 * <p><b>Two kinds of shape.</b> A cube block's shape (rounded leaves) is cosmetic: the engine draws it only
 * near the viewer (the detail radius) and the cube beyond, the LOD keeps the cube, and it is bound only while
 * the Cosmetic Shapes setting is on. A non-cube block's shape (the spiked wall's joined arms) is the block's
 * real form - its collision boxes follow the same table - so it is always bound and drawn at every distance.
 * An orientable block is bound once per registered facing state, turned like its stamp.
 */
final class CubeShapes {

    /** An id no cell ever holds (the block table is far smaller): the member of an empty tag set. */
    static final int NO_BLOCK = 0xFFFF;

    /**
     * One block's shape in one world: its table, native shape id, part models by SBO state (redefined in place when
     * a setting changes their flags), the plain cube's part model (-1: none) and whether it is cosmetic.
     */
    record Bound(BlockType type, MultipartShape shape, int shapeId, java.util.Map<String, Integer> models,
                 int cubeModel, boolean cosmetic) {
    }

    private CubeShapes() {
    }

    /** {@code shape}'s atoms, in its own order (mask bit {@code a} = atom {@code a}). */
    static List<CubeWorld.ShapeAtom> atoms(MultipartShape shape) {
        List<CubeWorld.ShapeAtom> out = new ArrayList<>(shape.atomCount());
        for (int a = 0; a < shape.atomCount(); a++) {
            MultipartData.Side side = shape.atomSide(a);
            int test = switch (shape.atomTest(a)) {
                case FULL_CUBE -> CubeWorld.SHAPE_TEST_CUBE;
                case SAME -> CubeWorld.SHAPE_TEST_SAME;
                case TAG -> CubeWorld.SHAPE_TEST_IDS;
            };
            int[] ids = test == CubeWorld.SHAPE_TEST_IDS ? shape.atomIds(a) : new int[0];
            if (test == CubeWorld.SHAPE_TEST_IDS && ids.length == 0) {
                ids = new int[]{NO_BLOCK}; // a tag no block carries never holds
            }
            out.add(new CubeWorld.ShapeAtom(side.dx, side.dy, side.dz, test, ids));
        }
        return out;
    }

    /**
     * {@code shape}'s rows with each part state's model ({@code modelOf} answers a defined model id, or a negative
     * value for a state without one: its rows are left out).
     */
    static List<CubeWorld.ShapeRow> rows(MultipartShape shape, ToIntFunction<String> modelOf) {
        List<MultipartData.Part> parts = shape.parts();
        List<CubeWorld.ShapeRow> out = new ArrayList<>(parts.size());
        for (int p = 0; p < parts.size(); p++) {
            int model = modelOf.applyAsInt(parts.get(p).state());
            if (model >= 0) {
                out.add(new CubeWorld.ShapeRow(model, shape.partCare(p), shape.partWant(p)));
            }
        }
        return out;
    }

    /** Defines {@code shape} as native shape {@code shapeId}; {@code cubeModel} = the plain cube's part model or -1. */
    static void define(CubeWorld world, int shapeId, MultipartShape shape, ToIntFunction<String> modelOf, int cubeModel) {
        world.defineShape(shapeId, atoms(shape), rows(shape, modelOf), cubeModel);
    }

    /**
     * (Re)binds every shape of {@code shapes} in {@code world}: cosmetic ones only when {@code cosmeticOn}
     * (unbound otherwise: the block meshes as its cube again), each orientable block also for every facing state
     * {@code states} already holds.
     */
    static void bindAll(CubeWorld world, List<Bound> shapes, boolean cosmeticOn, BlockStateRegistry states) {
        for (Bound b : shapes) {
            world.clearBlockShapes(b.type().getId());
            if (b.cosmetic() && !cosmeticOn) {
                continue;
            }
            world.bindBlockShape(b.type().getId(), -1, 0, b.shapeId(), 0);
            for (String name : states.names()) {
                bindState(world, b, states.find(name), name, cosmeticOn);
            }
        }
    }

    /**
     * Binds one registered state of an orientable block to its shape turned to that facing; does nothing for
     * other blocks or names that are not one of the block's facing states.
     */
    static void bindState(CubeWorld world, Bound b, int stateId, String name, boolean cosmeticOn) {
        if ((b.cosmetic() && !cosmeticOn) || !BlockFacing.isOrientable(b.type())) {
            return;
        }
        int turns = turnsOf(b.type(), name);
        if (turns >= 0) {
            world.bindBlockShape(b.type().getId(), VoxelLayers.STATE, stateId, b.shapeId(), turns);
        }
    }

    /**
     * The quarter turns of {@code type}'s facing state named {@code name} (a mesh-variant key, as the world's state
     * registry holds it), or -1 when it names none: the same projection {@code StampVariants} registers the turned
     * stamps under, so a facing draws its shape exactly as it drew its stamp.
     */
    static int turnsOf(BlockType type, String name) {
        for (StairState.Facing facing : StairState.Facing.values()) {
            String key = BlockRenderState.meshVariantKey(BlockFacing.stateStringFor(type, facing));
            if (key != null && key.equals(name)) {
                return facing.quarterTurns();
            }
        }
        return -1;
    }
}
