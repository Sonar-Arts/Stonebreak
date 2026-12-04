package com.stonebreak.blocks.torch;

import com.stonebreak.blocks.BlockMeta;
import com.openmason.engine.model.Facing;
import org.joml.Vector3f;

/**
 * Immutable parsed form of a placed torch's per-position state string.
 *
 * <p>Format: {@code torch:state=<Ground|Side>;facing=<NORTH|SOUTH|EAST|WEST>}
 * — the same {@code prefix:key=value;...} convention as doors. The {@code state}
 * value is the SBO state name (must match the states authored in
 * {@code SB_Torch_Placed.sbo}) and selects the clip the renderer plays.
 *
 * <p>{@code facing} is the one block {@link Facing}: the way the torch's front
 * points. The model is authored to the model standard, centred on the cell's
 * vertical axis, front -Z: the {@code Side} pose hangs off the +Z wall and leans
 * out toward -Z. So a side torch faces AWAY from its wall (the wall is
 * {@code facing.opposite()}), and a ground torch is the authored model (NORTH).
 * Rotating about the model origin IS rotating about the cell centre, so every
 * facing is a pure yaw of {@code 90 * quarterTurns}.
 */
public record TorchState(String renderState, Facing facing) {

    public static final String STATE_PREFIX = "torch:";
    /** SBO state names — must match the states inside SB_Torch_Placed.sbo. */
    public static final String GROUND = "Ground";
    public static final String SIDE = "Side";

    /** Half-width of the targeting / collision box (the model is only 2 px wide). */
    private static final float TARGET_HALF = 0.1875f;
    /** Side torch, along its facing from the cell centre: the wall edge, and how far into the cell the lean reaches. */
    private static final float WALL_EDGE = -0.5f;
    private static final float LEAN_REACH = -0.05f;
    /** Side torch ember, along its facing from the cell centre (it sits on the wall's side of the centre). */
    private static final double EMBER_ALONG = -0.22;

    public TorchState {
        renderState = SIDE.equalsIgnoreCase(renderState) ? SIDE : GROUND;
        facing = (facing == null || GROUND.equals(renderState)) ? BlockMeta.AUTHORED_FRONT : facing;
    }

    public static TorchState ground() {
        return new TorchState(GROUND, BlockMeta.AUTHORED_FRONT);
    }

    /** A torch on a wall, facing {@code front} - away from the wall, which lies at {@code front.opposite()}. */
    public static TorchState side(Facing front) {
        return new TorchState(SIDE, front);
    }

    /**
     * The state a torch takes when placed onto the face of a block whose outward
     * normal is {@code (nx, ny, nz)}, or {@code null} when that face cannot hold
     * a torch (the underside of a block). On a side face it faces out along the normal.
     */
    public static TorchState forPlacementNormal(int nx, int ny, int nz) {
        if (ny > 0) return ground();
        if (ny < 0) return null;
        return side(Facing.fromLook(nx, nz));
    }

    /** True when {@code raw} is a torch state string. */
    public static boolean isTorchState(String raw) {
        return raw != null && raw.startsWith(STATE_PREFIX);
    }

    /**
     * Parse a raw state string; tolerant of nulls, foreign prefixes and unknown
     * keys — anything unreadable is a ground torch, an unreadable facing the authored front.
     */
    public static TorchState parse(String raw) {
        String state = GROUND;
        Facing facing = BlockMeta.AUTHORED_FRONT;
        if (isTorchState(raw)) {
            for (String pair : raw.substring(STATE_PREFIX.length()).split(";")) {
                int eq = pair.indexOf('=');
                if (eq <= 0) continue;
                String key = pair.substring(0, eq).trim();
                String value = pair.substring(eq + 1).trim();
                switch (key) {
                    case "state" -> state = value;
                    case "facing" -> facing = Facing.parse(value, BlockMeta.AUTHORED_FRONT);
                    default -> { /* forward-compat: ignore unknown keys */ }
                }
            }
        }
        return new TorchState(state, facing);
    }

    public String toStateString() {
        return STATE_PREFIX + "state=" + renderState + ";facing=" + facing.name();
    }

    public boolean isSide() {
        return SIDE.equals(renderState);
    }

    /** Yaw the renderer spins the (cell-centred) model by: its facing's quarter turns, in degrees. */
    public float yawDegrees() {
        return 90f * facing.quarterTurns();
    }

    /** Offset from the torch cell to the block that supports it (below, or the wall behind it). */
    public int supportDx() { return isSide() ? -facing.dx() : 0; }
    public int supportDy() { return isSide() ? 0 : -1; }
    public int supportDz() { return isSide() ? -facing.dz() : 0; }

    /**
     * World-space targeting/breaking box {@code {minX,minY,minZ,maxX,maxY,maxZ}}.
     * Deliberately fatter than the 2 px model so the torch is hittable — the
     * ground torch is a 6 px column, the side torch a slanted 6 px box hugging
     * its wall (the model leans 22.5° into the cell from 1 px inside the wall).
     */
    public float[] worldAabb(int x, int y, int z) {
        float cx = x + 0.5f;
        float cz = z + 0.5f;
        if (!isSide()) {
            return new float[]{cx - TARGET_HALF, y, cz - TARGET_HALF,
                               cx + TARGET_HALF, y + 0.625f, cz + TARGET_HALF};
        }
        // Along the facing: from the wall edge to the lean's reach; across it: the 6 px width.
        float ax = cx + facing.dx() * WALL_EDGE, bx = cx + facing.dx() * LEAN_REACH;
        float az = cz + facing.dz() * WALL_EDGE, bz = cz + facing.dz() * LEAN_REACH;
        float wx = facing.dx() == 0 ? TARGET_HALF : 0f;
        float wz = facing.dz() == 0 ? TARGET_HALF : 0f;
        return new float[]{Math.min(ax, bx) - wx, y + 0.125f, Math.min(az, bz) - wz,
                           Math.max(ax, bx) + wx, y + 0.8125f, Math.max(az, bz) + wz};
    }

    /**
     * World-space position of the glowing ember — where the light is emitted
     * from. Ground: top of the 10 px stick. Side: the leaning stick's head,
     * ~0.2 blocks off the wall.
     */
    public Vector3f emberPosition(int x, int y, int z, Vector3f out) {
        org.joml.Vector3d d = emberPosition((long) x, y, z, new org.joml.Vector3d());
        return out.set((float) d.x, (float) d.y, (float) d.z);
    }

    /** {@link #emberPosition(int, int, int, Vector3f)} for any cell, in double (#445). */
    public org.joml.Vector3d emberPosition(long x, long y, long z, org.joml.Vector3d out) {
        double cx = x + 0.5;
        double cz = z + 0.5;
        if (!isSide()) {
            return out.set(cx, y + 0.6, cz);
        }
        return out.set(cx + facing.dx() * EMBER_ALONG, y + 0.68, cz + facing.dz() * EMBER_ALONG);
    }
}
