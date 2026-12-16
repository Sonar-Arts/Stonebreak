package com.stonebreak.mobs.entities.runes;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * How the Glint cantrip's orb of light trails its caster: it floats toward a spot fixed to the caster's view (up and
 * to the right of the eye, the top right of the first-person view) on a critically damped spring, so a turn of the
 * head or a jump moves it smoothly and late, never frantically. The spring is fed the eye's own (smoothed) velocity,
 * so walking or running in a straight line carries the orb along without it falling behind; only changes lag.
 *
 * <p>Plain maths, the same on the server (the authoritative orb, stepped from the caster's reported eye and look)
 * and on the caster's client (its own orb, stepped every frame from the camera, so the light the caster sees moves
 * at the frame rate rather than at the network's).
 */
public final class LightOrbFollow {

    /** A solid-block test at a world point (a spot inside a wall is pulled back toward the eye). */
    @FunctionalInterface
    public interface Solid {
        boolean at(double x, double y, double z);
    }

    /** Where the orb rests, in the view's own axes from the eye, blocks: ahead, to the right, up. */
    static final double AHEAD = 1.5, RIGHT = 0.7, UP = 0.42;
    /** The spring's natural frequency, rad/s: it settles in about two thirds of a second (smooth, not frantic). */
    static final double OMEGA = 4.5;
    /** How fast the eye-velocity estimate follows the eye, 1/s (smooths a 20 Hz report into a steady drift). */
    static final double VELOCITY_SMOOTHING = 8.0;
    /** Farther than this from its spot (a teleport, a respawn), the orb jumps there. */
    static final double SNAP_DISTANCE = 12.0;
    /** The orb never comes nearer the eye than this, blocks (it would fill the view or sit in the head). */
    static final double MIN_EYE_DISTANCE = 0.4;
    /** The longest step integrated at once, seconds (a long frame is cut into these). */
    private static final double MAX_STEP = 1.0 / 60.0;

    private final Vector3d position = new Vector3d();
    private final Vector3d velocity = new Vector3d();
    private final Vector3d eyeVelocity = new Vector3d();
    private final Vector3d lastEye = new Vector3d();
    private final Vector3d target = new Vector3d();
    private final Vector3d right = new Vector3d(1, 0, 0);
    private boolean hasEye;

    /** Starts the orb at {@code at}, at rest (it leaves the caster's fingertip). */
    public LightOrbFollow(Vector3dc at) {
        position.set(at);
    }

    /** Where the orb is now. */
    public Vector3dc position() {
        return position;
    }

    /** Puts the orb at {@code at}, at rest. */
    public void reset(Vector3dc at) {
        position.set(at);
        velocity.zero();
    }

    /**
     * Advances the orb {@code dt} seconds toward its spot by the caster's {@code eye} looking along {@code look}
     * (any length); {@code solid} may be null (no walls).
     */
    public void step(float dt, Vector3dc eye, Vector3fc look, Solid solid) {
        if (!(dt > 0f) || !Float.isFinite(dt) || eye == null || look == null) return;
        if (hasEye) {
            Vector3d moved = new Vector3d(eye).sub(lastEye);
            if (moved.lengthSquared() > SNAP_DISTANCE * SNAP_DISTANCE) {
                eyeVelocity.zero(); // a teleport, not a walk
            } else {
                eyeVelocity.lerp(moved.div(dt), 1.0 - Math.exp(-VELOCITY_SMOOTHING * dt));
            }
        }
        lastEye.set(eye);
        hasEye = true;
        spot(eye, look, solid, target);
        if (position.distanceSquared(target) > SNAP_DISTANCE * SNAP_DISTANCE) {
            position.set(target);
            velocity.set(eyeVelocity);
            return;
        }
        double left = dt;
        while (left > 1e-9) {
            double h = Math.min(MAX_STEP, left);
            left -= h;
            // x'' = w^2 (target - x) + 2w (targetVelocity - x'): critically damped, fed the eye's own velocity.
            // Position moves first and the spring then pulls from where it landed: integrating velocity first would
            // leave the orb resting one step (v * h) ahead of a steadily moving spot.
            position.fma(h, velocity);
            double ax = OMEGA * OMEGA * (target.x - position.x) + 2 * OMEGA * (eyeVelocity.x - velocity.x);
            double ay = OMEGA * OMEGA * (target.y - position.y) + 2 * OMEGA * (eyeVelocity.y - velocity.y);
            double az = OMEGA * OMEGA * (target.z - position.z) + 2 * OMEGA * (eyeVelocity.z - velocity.z);
            velocity.add(ax * h, ay * h, az * h);
        }
        // A sharp about-turn draws the orb's straight path through the caster's head: keep it out at arm's length.
        Vector3d fromEye = new Vector3d(position).sub(eye);
        double d = fromEye.length();
        if (d < MIN_EYE_DISTANCE) {
            if (d < 1e-6) fromEye.set(target).sub(eye);
            position.set(eye).fma(MIN_EYE_DISTANCE / Math.max(fromEye.length(), 1e-6), fromEye);
        }
    }

    /**
     * The orb's resting spot for an eye looking along {@code look}: {@link #AHEAD} ahead, {@link #RIGHT} to the right
     * and {@link #UP} up in the view's own axes, pulled toward the eye while it would sit inside a solid block.
     */
    public Vector3d spot(Vector3dc eye, Vector3fc look, Solid solid, Vector3d dest) {
        Vector3d f = new Vector3d(look.x(), look.y(), look.z());
        if (f.lengthSquared() < 1e-12) f.set(0, 0, -1);
        f.normalize();
        Vector3d r = new Vector3d(f).cross(0, 1, 0);
        if (r.lengthSquared() > 1e-6) right.set(r.normalize()); // straight up or down: keep the last right
        Vector3d u = new Vector3d(right).cross(f).normalize();
        for (double s = 1.0; ; s *= 0.6) {
            dest.set(eye).fma(AHEAD * s, f).fma(RIGHT * s, right).fma(UP * s, u);
            if (solid == null || s < 0.2 || !solid.at(dest.x, dest.y, dest.z)) return dest;
        }
    }

    /** The unit look direction of a camera yaw / pitch, degrees ({@code Camera}'s convention, as players replicate). */
    public static Vector3f look(double yawDegrees, double pitchDegrees) {
        double yaw = Math.toRadians(yawDegrees), pitch = Math.toRadians(pitchDegrees);
        return new Vector3f((float) (Math.cos(yaw) * Math.cos(pitch)), (float) Math.sin(pitch),
                (float) (Math.sin(yaw) * Math.cos(pitch)));
    }
}
