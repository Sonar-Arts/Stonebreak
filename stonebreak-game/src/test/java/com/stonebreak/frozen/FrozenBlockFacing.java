package com.stonebreak.frozen;

import com.stonebreak.blocks.BlockType;

import com.openmason.engine.model.Facing;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public final class FrozenBlockFacing {

    private FrozenBlockFacing() {
    }

    /** True when {@code type}'s model is drawn turned to its stored facing. */
    public static boolean isOrientable(BlockType type) {
        return type != null && (type == BlockType.PALISADE || FrozenSboFacing.enabled(type));
    }

    /** The state string (and stamp-cache key) for {@code facing}, or null when {@code type} doesn't turn. */
    public static String stateStringFor(BlockType type, Facing facing) {
        if (type == null) return null;
        if (type == BlockType.PALISADE) return FrozenPalisadeState.stateStringFor(facing);
        if (FrozenSboFacing.enabled(type)) return FrozenBlockMeta.withFacing(null, facing);
        return null;
    }

    /**
     * Quarter turns about +Y from the authored model that {@code rawState} asks for; 0 when the block doesn't
     * turn. Takes the RAW state ({@code World.getRawBlockStateAt}): the generic facing lives in the block meta.
     */
    public static int quarterTurns(BlockType type, String rawState) {
        if (type == null) return 0;
        if (type == BlockType.PALISADE) return FrozenPalisadeState.parse(FrozenBlockMeta.payload(rawState)).facing().quarterTurns();
        if (FrozenSboFacing.enabled(type)) return FrozenBlockMeta.quarterTurns(rawState);
        return 0;
    }

    /**
     * Quarter turns of a mesh-variant key (as the world's state registry holds it) for {@code type}, or -1 when the
     * key names none of its facings. The generic facing's keys end in {@code ^<FACING>}
     * ({@code FrozenBlockRenderState.facingKey}), the authored front being the plain variant.
     */
    public static int quarterTurnsOfKey(BlockType type, String key) {
        if (type == null || key == null) return -1;
        if (FrozenSboFacing.enabled(type)) {
            int sep = key.lastIndexOf(FrozenBlockMeta.SEP);
            if (sep < 0) return -1;
            String name = key.substring(sep + 1);
            for (Facing f : Facing.values()) {
                if (f.name().equals(name)) return f.quarterTurns();
            }
            return -1;
        }
        for (Facing facing : Facing.values()) {
            String k = FrozenBlockRenderState.meshVariantKey(stateStringFor(type, facing));
            if (k != null && k.equals(key)) {
                return facing.quarterTurns();
            }
        }
        return -1;
    }
}
