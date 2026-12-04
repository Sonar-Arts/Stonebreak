package com.stonebreak.blocks;

/**
 * A horizontal facing: the way a model's front points.
 *
 * <p>The model standard: every model (block, mob, item model, vehicle) is authored with its front on -Z, its right on
 * +X and up +Y - Open Mason's authoring and import convention. An unturned model therefore faces {@link #NORTH}, and
 * {@link #quarterTurns()} is exactly how far the authored model turns about +Y (JOML {@code rotateY}, as the stamps
 * and the renderer turn it) to face this way: one quarter turn takes -Z to -X, so NORTH 0, WEST 1, SOUTH 2, EAST 3.
 * No model carries a correction: a model that does not face -Z is re-authored, not offset.
 *
 * <p>Shared by the generic SBO facing ({@link SboFacing}, stored in {@link BlockMeta}) and the blocks that keep a
 * facing in their own state (the spiked wall leans its front way, stalagmites). Saves store facing NAMES, so this
 * numbering is free to describe the model standard.
 */
public enum Facing {
    NORTH(0, 0, -1),
    WEST(1, -1, 0),
    SOUTH(2, 0, 1),
    EAST(3, 1, 0);

    private final int quarterTurns;
    private final int dx;
    private final int dz;

    Facing(int quarterTurns, int dx, int dz) {
        this.quarterTurns = quarterTurns;
        this.dx = dx;
        this.dz = dz;
    }

    /** Quarter turns about +Y (JOML {@code rotateY}) that bring an authored (-Z front) model round to this facing. */
    public int quarterTurns() {
        return quarterTurns;
    }

    /** The world X step this facing points along (-1, 0 or 1). */
    public int dx() {
        return dx;
    }

    /** The world Z step this facing points along (-1, 0 or 1). */
    public int dz() {
        return dz;
    }

    /** The facing of a model turned {@code quarterTurns} quarter turns from its authored front. */
    public static Facing ofQuarterTurns(int quarterTurns) {
        int t = Math.floorMod(quarterTurns, 4);
        for (Facing f : values()) {
            if (f.quarterTurns == t) return f;
        }
        return NORTH;
    }

    /** The facing a half turn away. */
    public Facing opposite() {
        return ofQuarterTurns(quarterTurns + 2);
    }

    /** Parses a facing name (case-insensitive); anything else is SOUTH. */
    public static Facing fromString(String s) {
        if (s != null) {
            for (Facing f : values()) {
                if (f.name().equalsIgnoreCase(s)) return f;
            }
        }
        return SOUTH;
    }

    /**
     * The horizontal direction a viewer with this camera yaw is looking. Yaw follows the camera convention used
     * everywhere in the game: {@code front = (cos yaw, _, sin yaw)}, so 0 degrees is +X (east) and 90 is +Z (south).
     */
    public static Facing fromYaw(float yawDegrees) {
        double yaw = Math.toRadians(yawDegrees);
        return fromLook((float) Math.cos(yaw), (float) Math.sin(yaw));
    }

    /** The horizontal direction a look vector points at. */
    public static Facing fromLook(float dx, float dz) {
        if (Math.abs(dx) > Math.abs(dz)) {
            return dx > 0 ? EAST : WEST;
        }
        return dz > 0 ? SOUTH : NORTH;
    }
}
