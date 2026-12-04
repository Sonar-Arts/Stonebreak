package com.stonebreak.blocks;

import java.util.Objects;

/**
 * Single source of truth for the part of a per-block state string that the
 * chunk mesher cares about.
 *
 * <p>A block's state selects which mesh variant gets baked — a lit furnace, a
 * stair's facing — and {@link #meshVariantKey} names that variant. It is the
 * key the SBO stamp cache is populated under, so the projection here and the
 * registration in the renderer have to agree exactly or a block silently falls
 * back to its default, un-rotated mesh.
 *
 * <p>Most state strings <em>are</em> their own variant key. The exception is a
 * string that carries volatile payload alongside the variant: a furnace's
 * string also holds its inventory and cook progress, which change every tick,
 * so only its {@code state=} value names the mesh. A crafting table's string is
 * payload only (its grid) and names no variant at all.
 *
 * <p>{@link #affectsMesh} follows from the same projection, and both the local
 * edit path ({@code World.setBlockStateAt}) and the authoritative network echo
 * consult it, so a facing written by the server and one predicted by the
 * placing client rebuild identically.
 */
public final class BlockRenderState {

    /** Marks the variant-naming key inside a payload-carrying state string. */
    private static final String STATE_KEY = "state=";

    private BlockRenderState() {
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
        String variant = payloadVariantKey(BlockMeta.payload(raw));
        // Block meta: a generic facing (SboFacing) turns the mesh, so it is part of the key; the
        // authored front needs no rotated stamp. An anim state never changes the mesh.
        int turns = BlockMeta.quarterTurns(raw);
        if (turns == 0) {
            return variant;
        }
        return facingKey(variant, BlockMeta.facing(raw));
    }

    /** The mesh-variant key of payload variant {@code variant} (null = the default model) turned to {@code facing}. */
    public static String facingKey(String variant, com.openmason.engine.model.Facing facing) {
        if (facing == null || facing.quarterTurns() == 0) {
            return variant;
        }
        return (variant == null ? "" : variant) + BlockMeta.SEP + facing.name();
    }

    /** {@link #meshVariantKey} of a payload alone (no block meta). */
    private static String payloadVariantKey(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        if (com.stonebreak.blocks.workbench.WorkbenchState.isWorkbenchState(raw)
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
