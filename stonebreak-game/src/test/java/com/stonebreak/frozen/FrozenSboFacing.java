package com.stonebreak.frozen;

import com.stonebreak.blocks.BlockType;

import com.stonebreak.blocks.registry.BlockRegistry;
import com.openmason.engine.model.Facing;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public final class FrozenSboFacing {

    private static final Map<BlockType, Boolean> ENABLED = new ConcurrentHashMap<>();

    static {
        com.stonebreak.assets.AssetCaches.onReload(com.stonebreak.assets.AssetCaches.From.SBO, ENABLED::clear);
    }

    private FrozenSboFacing() {
    }

    /** True when {@code type}'s SBO asks for the generic facing. */
    public static boolean enabled(BlockType type) {
        if (type == null || type == BlockType.AIR) return false;
        return ENABLED.computeIfAbsent(type, t -> BlockRegistry.getInstance().getById(t.getId())
                .map(e -> e.properties() != null && e.properties().facing())
                .orElse(false));
    }

    /** The facing a block placed by someone looking along {@code (lookX, lookZ)} takes: its front toward them. */
    public static Facing placedFacing(float lookX, float lookZ) {
        return Facing.fromLook(-lookX, -lookZ);
    }

    /**
     * The facing {@code type} takes when placed by someone looking along {@code (lookX, lookZ)}. A corner wall is
     * authored with its open quarter at -X/-Z, an eighth turn from the front, so its facing is the way back to the
     * placer turned by that eighth: the open quarter ends up toward them, whichever diagonal they look along.
     */
    public static Facing placedFacing(BlockType type, float lookX, float lookZ) {
        return type.isCornerWall() ? Facing.fromLook(lookZ - lookX, -lookX - lookZ) : placedFacing(lookX, lookZ);
    }

    /** Same, from a camera yaw (the server's fallback when a placement carries no proposal). */
    public static Facing placedFacing(BlockType type, float yawDegrees) {
        double yaw = Math.toRadians(yawDegrees);
        return placedFacing(type, (float) Math.cos(yaw), (float) Math.sin(yaw));
    }

    /** {@link #placedFacing(float, float)} from a camera yaw. */
    public static Facing placedFacing(float yawDegrees) {
        double yaw = Math.toRadians(yawDegrees);
        return placedFacing((float) Math.cos(yaw), (float) Math.sin(yaw));
    }

    /** The facing whose front points along {@code (dx, dz)} (e.g. a camp chest toward its fire). */
    public static Facing frontToward(float dx, float dz) {
        return Facing.fromLook(dx, dz);
    }

    /**
     * {@code placementState} with the proposed {@code facing} added - always written out, the authored front
     * included, so the server takes the placer's facing rather than re-deriving it from a yaw a tick old.
     */
    public static String propose(String placementState, Facing facing) {
        return FrozenBlockMeta.with(placementState, FrozenBlockMeta.FACING, facing.name());
    }
}
