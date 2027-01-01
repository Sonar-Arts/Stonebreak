package com.stonebreak.frozen;

import org.joml.Vector3f;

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
public final class FrozenPlayerBodyOrientation {

    /** How fast the lower body can turn, in degrees per second. */
    private static final float BODY_TURN_DEG_PER_SEC = 600f;
    /** Horizontal speed (blocks/frame) above which the body faces movement. */
    private static final float WALK_SPEED_THRESHOLD = 0.5f;

    /** Lower-body facing in model space (degrees). */
    private float bodyYaw = 0f;
    private boolean bodyYawInitialized = false;

    /**
     * Recomputes the body facing for this frame.
     *
     * @param dt       frame delta in seconds
     * @param velocity current velocity (only the horizontal X/Z components are used)
     * @param lookYaw  where the player is looking, in model space (see
     *                 {@code ModelFacing.yawToward} applied to the camera front)
     */
    public void update(float dt, Vector3f velocity, float lookYaw) {
        if (!bodyYawInitialized) {
            bodyYaw = lookYaw;
            bodyYawInitialized = true;
        }

        float horizSpeed = (float) Math.sqrt(velocity.x * velocity.x + velocity.z * velocity.z);
        float targetYaw;
        if (horizSpeed > WALK_SPEED_THRESHOLD) {
            // Moving: face the horizontal movement direction.
            targetYaw = com.openmason.engine.model.ModelFacing.yawToward(velocity.x, velocity.z);
        } else {
            // Idle: face the look direction so the body turns to where the player
            // looks. The head leads via the residual in getHeadYaw().
            targetYaw = lookYaw;
        }
        turnToward(targetYaw, dt);
    }

    /**
     * Pins the body to {@code seatYaw} (model space) — a seated figure faces its seat, and the
     * head swivels from there.
     */
    public void seat(float seatYaw) {
        bodyYaw = seatYaw;
        bodyYawInitialized = true;
    }

    /** Lower-body facing in model space (degrees); base yaw for the body model. */
    public float getBodyYaw() {
        return bodyYaw;
    }

    /**
     * Where the head should look relative to the body: the look yaw minus the body facing, wrapped to (-180, 180].
     * Unclamped: the animation graph's look limits clamp it (#460).
     */
    public float getHeadYaw(float lookYaw) {
        return wrapDegrees(lookYaw - bodyYaw);
    }

    /** Head pitch: the look pitch as is (the animation graph's look limits clamp it, #460). */
    public float getHeadPitch(float lookPitch) {
        return lookPitch;
    }

    /** Smoothly rotates {@link #bodyYaw} toward {@code targetYaw} at the turn rate. */
    private void turnToward(float targetYaw, float dt) {
        float delta = wrapDegrees(targetYaw - bodyYaw);
        float maxStep = BODY_TURN_DEG_PER_SEC * dt;
        if (Math.abs(delta) <= maxStep) {
            bodyYaw = targetYaw;
        } else {
            bodyYaw += Math.signum(delta) * maxStep;
        }
    }

    /** Normalizes an angle in degrees to the range (-180, 180]. */
    private static float wrapDegrees(float deg) {
        deg %= 360f;
        if (deg > 180f) deg -= 360f;
        else if (deg <= -180f) deg += 360f;
        return deg;
    }
}
