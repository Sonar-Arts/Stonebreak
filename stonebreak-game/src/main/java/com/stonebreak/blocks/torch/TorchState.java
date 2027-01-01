package com.stonebreak.blocks.torch;

import com.stonebreak.abi.BlocksAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.BlocksAbi.sbg_torch;
import com.stonebreak.blocks.BlockMeta;
import com.openmason.engine.model.Facing;
import org.joml.Vector3f;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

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
        try (Scratch s = Scratch.open()) {
            MemorySegment torch = s.bytes(sbg_torch.BYTES);
            return BlocksAbi.sbg_torch_on(nx, ny, nz, torch) == 0 ? null : of(torch);
        }
    }

    /**
     * Parse a raw state string; tolerant of nulls, foreign prefixes and unknown
     * keys — anything unreadable is a ground torch, an unreadable facing the authored front.
     */
    public static TorchState parse(String raw) {
        try (Scratch s = Scratch.open()) {
            MemorySegment torch = s.bytes(sbg_torch.BYTES);
            BlocksAbi.sbg_torch_parse(s.of(raw), torch);
            return of(torch);
        }
    }

    private static TorchState of(MemorySegment torch) {
        return new TorchState(sbg_torch.get_side(torch) != 0 ? SIDE : GROUND, Facing.ofQuarterTurns(sbg_torch.get_facing(torch)));
    }

    /** A {@code sbg_torch}. */
    MemorySegment in(Scratch s) {
        MemorySegment torch = s.bytes(sbg_torch.BYTES);
        BlocksAbi.sbg_torch_make(isSide() ? 1 : 0, facing.quarterTurns(), torch);
        return torch;
    }

    public String toStateString() {
        try (Scratch s = Scratch.open()) {
            MemorySegment torch = in(s);
            return s.text((out, cap) -> BlocksAbi.sbg_torch_state(torch, out, cap));
        }
    }

    public boolean isSide() {
        return SIDE.equals(renderState);
    }

    /** Yaw the renderer spins the (cell-centred) model by: its facing's quarter turns, in degrees. */
    public float yawDegrees() {
        return 90f * facing.quarterTurns();
    }

    /** Offset from the torch cell to the block that supports it (below, or the wall behind it). */
    public int supportDx() { return support(0); }
    public int supportDy() { return support(1); }
    public int supportDz() { return support(2); }

    private int support(int axis) {
        try (Scratch s = Scratch.open()) {
            return sbg_torch.get_support(in(s), axis);
        }
    }

    /**
     * World-space targeting/breaking box {@code {minX,minY,minZ,maxX,maxY,maxZ}}.
     * Deliberately fatter than the 2 px model so the torch is hittable — the
     * ground torch is a 6 px column, the side torch a slanted 6 px box hugging
     * its wall (the model leans 22.5° into the cell from 1 px inside the wall).
     */
    public float[] worldAabb(int x, int y, int z) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(24);
            BlocksAbi.sbg_torch_box(in(s), x, y, z, out);
            return Scratch.floats(out, 6);
        }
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
        try (Scratch s = Scratch.open()) {
            MemorySegment at = s.bytes(24);
            BlocksAbi.sbg_torch_ember(in(s), x, y, z, at);
            return out.set(at.get(ValueLayout.JAVA_DOUBLE, 0), at.get(ValueLayout.JAVA_DOUBLE, 8), at.get(ValueLayout.JAVA_DOUBLE, 16));
        }
    }
}
