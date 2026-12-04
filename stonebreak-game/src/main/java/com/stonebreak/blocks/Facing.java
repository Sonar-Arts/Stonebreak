package com.stonebreak.blocks;

/**
 * A horizontal facing: which way a block's authored front (+Z, SOUTH) has been turned. Shared by the generic SBO
 * facing ({@link SboFacing}, stored in {@link BlockMeta}) and the blocks that keep a facing in their own state
 * (the spiked wall, stalagmites). {@code quarterTurns} is how far the authored model turns about +Y to reach it
 * (JOML {@code rotateY}: one quarter turn takes +Z onto +X).
 */
public enum Facing {
    SOUTH(0),
    EAST(1),
    NORTH(2),
    WEST(3);

    private final int quarterTurns;

    Facing(int quarterTurns) {
        this.quarterTurns = quarterTurns;
    }

    /** Quarter turns about +Y from the authored (SOUTH) model. */
    public int quarterTurns() {
        return quarterTurns;
    }

    /** The facing {@code quarterTurns} quarter turns on from SOUTH. */
    public static Facing ofQuarterTurns(int quarterTurns) {
        int t = Math.floorMod(quarterTurns, 4);
        for (Facing f : values()) {
            if (f.quarterTurns == t) return f;
        }
        return SOUTH;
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
