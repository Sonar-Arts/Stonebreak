package com.stonebreak.blocks;

import com.stonebreak.abi.BlocksAbi;
import com.stonebreak.abi.Scratch;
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
        if (raw == null) return null;
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> BlocksAbi.sbg_state_mesh_key(s.of(raw), out, cap));
        }
    }

    /** The mesh-variant key of payload variant {@code variant} (null = the default model) turned to {@code facing}. */
    public static String facingKey(String variant, com.openmason.engine.model.Facing facing) {
        if (facing == null) return variant;
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> BlocksAbi.sbg_state_facing_key(s.of(variant), facing.quarterTurns(), out, cap));
        }
    }

    /** True when moving from {@code previous} to {@code next} changes what is drawn. */
    public static boolean affectsMesh(String previous, String next) {
        return !Objects.equals(meshVariantKey(previous), meshVariantKey(next));
    }
}
