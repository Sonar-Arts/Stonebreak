package com.stonebreak.frozen;

import com.stonebreak.blocks.BlockType;

import java.util.Objects;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public final class FrozenBlockRenderState {

    /** Marks the variant-naming key inside a payload-carrying state string. */
    private static final String STATE_KEY = "state=";

    private FrozenBlockRenderState() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * The mesh variant a raw state string selects, or {@code null} for none.
     *
     * <p>A {@code prefix:...state=<value>...} string projects down to just
     * {@code <value>}; a payload-only string (crafting-table grid) projects to
     * {@code null}; anything else is returned whole.
     */
    public static String meshVariantKey(String raw) {
        String variant = payloadVariantKey(FrozenBlockMeta.payload(raw));
        // Block meta: a generic facing (FrozenSboFacing) turns the mesh, so it is part of the key; the
        // authored front needs no rotated stamp. An anim state never changes the mesh.
        int turns = FrozenBlockMeta.quarterTurns(raw);
        if (turns == 0) {
            return variant;
        }
        return facingKey(variant, FrozenBlockMeta.facing(raw));
    }

    /** The mesh-variant key of payload variant {@code variant} (null = the default model) turned to {@code facing}. */
    public static String facingKey(String variant, com.openmason.engine.model.Facing facing) {
        if (facing == null || facing.quarterTurns() == 0) {
            return variant;
        }
        return (variant == null ? "" : variant) + FrozenBlockMeta.SEP + facing.name();
    }

    /** {@link #meshVariantKey} of a payload alone (no block meta). */
    private static String payloadVariantKey(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        if (com.stonebreak.blocks.workbench.LegacyWorkbenchGrid.isGrid(raw)
                || com.stonebreak.blocks.container.ChestState.isChestState(raw)
                || com.stonebreak.blocks.meatrack.MeatRackState.isMeatRackState(raw)) {
            return null; // slot edits must never remesh the chunk
        }
        if (com.stonebreak.blocks.leaves.LeafState.isPlaced(raw)) {
            return null; // the placed-leaf marker only steers decay; it draws nothing
        }
        int colon = raw.indexOf(':');
        if (colon < 0) {
            return raw;
        }
        int stateKey = raw.indexOf(STATE_KEY, colon + 1);
        if (stateKey < 0) {
            return raw; // no volatile payload to strip — the string is the key
        }
        int valueStart = stateKey + STATE_KEY.length();
        int semi = raw.indexOf(';', valueStart);
        return semi < 0 ? raw.substring(valueStart) : raw.substring(valueStart, semi);
    }

    /** True when moving from {@code previous} to {@code next} changes what is drawn. */
    public static boolean affectsMesh(String previous, String next) {
        return !Objects.equals(meshVariantKey(previous), meshVariantKey(next));
    }
}
