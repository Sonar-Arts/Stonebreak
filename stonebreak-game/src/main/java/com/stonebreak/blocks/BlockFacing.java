package com.stonebreak.blocks;

import com.stonebreak.blocks.palisade.PalisadeState;
import com.openmason.engine.model.Facing;

/**
 * The blocks whose model turns with a stored facing - the spiked wall (in its own state string),
 * and every block whose SBO switches on the generic facing ({@link SboFacing}, kept in the cell's
 * {@link BlockMeta}: stairs, chests, ...) - and how far a given state turns it. One rule for the
 * renderer that bakes the turned stamps and the mesher that picks one, so the two can't disagree.
 */
public final class BlockFacing {

    private BlockFacing() {
    }

    /** True when {@code type}'s model is drawn turned to its stored facing. */
    public static boolean isOrientable(BlockType type) {
        return type != null && (type == BlockType.PALISADE || SboFacing.enabled(type));
    }

    /** The state string (and stamp-cache key) for {@code facing}, or null when {@code type} doesn't turn. */
    public static String stateStringFor(BlockType type, Facing facing) {
        if (type == null) return null;
        if (type == BlockType.PALISADE) return PalisadeState.stateStringFor(facing);
        if (SboFacing.enabled(type)) return BlockMeta.withFacing(null, facing);
        return null;
    }

    /**
     * Quarter turns about +Y from the authored model that {@code rawState} asks for; 0 when the block doesn't
     * turn. Takes the RAW state ({@code World.getRawBlockStateAt}): the generic facing lives in the block meta.
     */
    public static int quarterTurns(BlockType type, String rawState) {
        if (type == null) return 0;
        if (type == BlockType.PALISADE) return PalisadeState.parse(BlockMeta.payload(rawState)).facing().quarterTurns();
        if (SboFacing.enabled(type)) return BlockMeta.quarterTurns(rawState);
        return 0;
    }

    /**
     * Quarter turns of a mesh-variant key (as the world's state registry holds it) for {@code type}, or -1 when the
     * key names none of its facings. The generic facing's keys end in {@code ^<FACING>}
     * ({@code BlockRenderState.facingKey}), the authored front being the plain variant.
     */
    public static int quarterTurnsOfKey(BlockType type, String key) {
        if (type == null || key == null) return -1;
        if (SboFacing.enabled(type)) {
            int sep = key.lastIndexOf(BlockMeta.SEP);
            if (sep < 0) return -1;
            String name = key.substring(sep + 1);
            for (Facing f : Facing.values()) {
                if (f.name().equals(name)) return f.quarterTurns();
            }
            return -1;
        }
        for (Facing facing : Facing.values()) {
            String k = BlockRenderState.meshVariantKey(stateStringFor(type, facing));
            if (k != null && k.equals(key)) {
                return facing.quarterTurns();
            }
        }
        return -1;
    }
}
