package com.stonebreak.player;

import com.stonebreak.player.animation.PlayerBodyAnimator;
import com.stonebreak.player.animation.PlayerPoseInputs;
import org.joml.Vector3f;

/**
 * The local player's body: its facing ({@link PlayerBodyOrientation}) and its pose, the player animation graph
 * driven by the same inputs a remote copy of this player gets ({@link PlayerPoseInputs} from the replicated state
 * flags, #457). Advanced once per tick by {@link PlayerUpdatePipeline}; the third-person figure, its shadow and the
 * main menu preview draw {@link #animator()}'s palette.
 */
final class PlayerBodyAnimation {

    // Third-person body facing + head look angles, decoupled from the first-person camera: the camera only supplies
    // a look yaw/pitch; this decides how the body turns to follow movement and the look direction.
    private final PlayerBodyOrientation bodyOrientation = new PlayerBodyOrientation();
    private final PlayerPoseInputs inputs = new PlayerPoseInputs();
    private PlayerBodyAnimator animator;
    /** Vertex groups the body hides (covered skin, #172); applied to the animator once it exists. */
    private java.util.Set<String> hiddenGroups = java.util.Set.of();

    /** Turns the body (movement / look; a seat overrides it). */
    void orient(float dt, Vector3f velocity, Vector3f cameraFront, boolean seated, float seatYaw) {
        float lookModelYaw = PlayerBodyOrientation.modelYawFromDirection(cameraFront.x, cameraFront.z);
        bodyOrientation.update(dt, velocity, lookModelYaw);
        if (seated) bodyOrientation.seat(seatYaw);
    }

    /** Seconds left of the swing loop's hold after the last swing ({@link PlayerPoseInputs#ACTION_HOLD_SECONDS}). */
    private float holdLeft;

    /** Poses the body for this tick from the player's replicated-style state. */
    void animate(float dt, short stateFlags, float horizontalSpeed, boolean seated, float headYaw, float headPitch,
                 int heldKind, float bowDraw, PlayerBodyAnimator.Events events) {
        if (animator == null) {
            animator = PlayerBodyAnimator.player();
            animator.setHiddenGroups(hiddenGroups);
        }
        inputs.set(stateFlags, horizontalSpeed, seated, headYaw, headPitch).held(heldKind, bowDraw);
        // The owner may see this body in first person (#462): the view layer only shapes that view, never the body.
        inputs.firstPerson = 1f;
        if (inputs.attacking) {
            holdLeft = PlayerPoseInputs.ACTION_HOLD_SECONDS;
        } else if (Float.isFinite(dt) && dt > 0f) {
            holdLeft = Math.max(0f, holdLeft - dt);
        }
        inputs.actionHold = inputs.attacking || holdLeft > 0f;
        animator.update(dt, inputs, events);
    }

    PlayerBodyOrientation getBodyOrientation() { return bodyOrientation; }

    /** Hides these vertex groups on the body in every pass (see {@link PlayerBodyAnimator#setHiddenGroups}). */
    void setHiddenGroups(java.util.Collection<String> groups) {
        hiddenGroups = groups == null ? java.util.Set.of() : java.util.Set.copyOf(groups);
        if (animator != null) animator.setHiddenGroups(hiddenGroups);
    }

    java.util.Set<String> hiddenGroups() { return hiddenGroups; }

    /** The body's animator; null before the first tick. */
    PlayerBodyAnimator animator() { return animator; }
}
