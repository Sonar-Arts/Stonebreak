package com.stonebreak.blocks.stairs;

import com.stonebreak.blocks.BlockMeta;
import com.openmason.engine.model.Facing;

/**
 * Stair facing helpers. Stairs use the generic SBO facing ({@code gameProperties.facing},
 * {@link com.stonebreak.blocks.SboFacing}); the model is authored like every model, front (the low step) at -Z,
 * climbing toward +Z. The generic facing turns that front toward the placer, so a staircase ascends away from them,
 * and one that ascends toward A has the generic facing {@code A.opposite()} ({@link #genericFacing}).
 */
public final class StairState {

    private StairState() {
    }

    /** The generic facing of a staircase that ascends toward {@code ascending}: its front faces the other way. */
    public static Facing genericFacing(Facing ascending) {
        return ascending.opposite();
    }

    /** The whole raw state (block meta) of a stair that ascends toward {@code climb}; {@code "^"} when unturned. */
    public static String climbing(Facing climb) {
        return BlockMeta.whole(BlockMeta.withFacing(null, genericFacing(climb)));
    }

    /** The direction a stair with generic facing {@code facing} ascends toward (none: the authored, south). */
    public static Facing ascending(Facing facing) {
        return (facing == null ? BlockMeta.AUTHORED_FRONT : facing).opposite();
    }
}
