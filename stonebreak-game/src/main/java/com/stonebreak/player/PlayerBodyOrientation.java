package com.stonebreak.player;

import com.stonebreak.abi.FiguresAbi;
import com.stonebreak.abi.FiguresAbi.sbg_turn;
import org.joml.Vector3f;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * Owns the third-person body's facing and derives the head look angles.
 *
 * <p>This is deliberately decoupled from the first-person {@link Camera}: the
 * camera only contributes a {@code lookYaw}/{@code lookPitch} aim, and this class
 * decides how the body turns in response. The body faces its movement direction
 * while walking, and — when stationary — rotates to face the look direction so the
 * model visibly turns to where the player is looking. The head leads the turn via
 * the residual look offset, then the body settles facing the look direction. The
 * head's look limits are the player animation graph's ({@code aim} on
 * {@code role:head}, #460), not this class's.
 *
 * <p>All yaw values are model yaws (degrees): the player model faces -Z like every
 * model, so {@code ModelFacing.yawToward} converts a world XZ direction (camera
 * front, velocity, …) into this space.
 */
public final class PlayerBodyOrientation {

    /** {@code sbg_turn}: libstonebreak has the rule ({@code stonebreak/figures.h}). */
    private final MemorySegment turn = sbg_turn.allocate(Arena.ofAuto());

    /**
     * Recomputes the body facing for this frame.
     *
     * @param dt       frame delta in seconds
     * @param velocity current velocity (only the horizontal X/Z components are used)
     * @param lookYaw  where the player is looking, in model space (see
     *                 {@code ModelFacing.yawToward} applied to the camera front)
     */
    public void update(float dt, Vector3f velocity, float lookYaw) {
        FiguresAbi.sbg_turn_update(turn, dt, velocity.x, velocity.z, lookYaw);
    }

    /**
     * Pins the body to {@code seatYaw} (model space) — a seated figure faces its seat, and the
     * head swivels from there.
     */
    public void seat(float seatYaw) {
        sbg_turn.set_yaw(turn, seatYaw);
        sbg_turn.set_known(turn, 1);
    }

    /** Lower-body facing in model space (degrees); base yaw for the body model. */
    public float getBodyYaw() {
        return sbg_turn.get_yaw(turn);
    }

    /**
     * Where the head should look relative to the body: the look yaw minus the body facing, wrapped to (-180, 180].
     * Unclamped: the animation graph's look limits clamp it (#460).
     */
    public float getHeadYaw(float lookYaw) {
        return FiguresAbi.sbg_turn_head(getBodyYaw(), lookYaw);
    }

    /** Head pitch: the look pitch as is (the animation graph's look limits clamp it, #460). */
    public float getHeadPitch(float lookPitch) {
        return lookPitch;
    }
}
