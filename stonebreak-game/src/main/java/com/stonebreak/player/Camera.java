package com.stonebreak.player;

import com.openmason.engine.rendering.RenderOrigin;
import com.stonebreak.abi.PlayerAbi;
import com.stonebreak.abi.PlayerAbi.sbg_camera;
import com.stonebreak.abi.PlayerAbi.sbg_view;
import com.stonebreak.abi.Scratch;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * The player's view ({@code sbg_camera}): where it looks by yaw and pitch, and the scripted shots (the battle camera) that may take it over for a
 * while and leave the player's own view as it was.
 *
 * <p>The vectors that are handed out follow the camera; they are to be read.
 */
public class Camera {

    private final MemorySegment self = Arena.ofAuto().allocate(sbg_camera.BYTES, 8);
    private final Basis own = new Basis(self.asSlice(sbg_camera.own, sbg_view.BYTES));
    private final Basis scene = new Basis(self.asSlice(sbg_camera.scene, sbg_view.BYTES));

    /** One {@code sbg_view} as JOML's vectors. */
    private record Basis(MemorySegment view, Vector3d position, Vector3f front, Vector3f up, Vector3f right) {
        Basis(MemorySegment view) {
            this(view, new Vector3d(), new Vector3f(), new Vector3f(), new Vector3f());
        }

        void read() {
            position.set(sbg_view.get_x(view), sbg_view.get_y(view), sbg_view.get_z(view));
            front.set(sbg_view.get_front(view, 0), sbg_view.get_front(view, 1), sbg_view.get_front(view, 2));
            up.set(sbg_view.get_up(view, 0), sbg_view.get_up(view, 1), sbg_view.get_up(view, 2));
            right.set(sbg_view.get_right(view, 0), sbg_view.get_right(view, 1), sbg_view.get_right(view, 2));
        }
    }

    /** Creates a camera with default values. */
    public Camera() {
        reset();
    }

    /** The {@code sbg_camera}. Who moves it there calls {@link #moved}. */
    public MemorySegment handle() {
        return self;
    }

    /** The player's own view was changed on the native side. */
    public void moved() {
        own.read();
    }

    private Basis current() {
        return isCinematicActive() ? scene : own;
    }

    /**
     * The view matrix for scene rendering, built in <b>render space</b> — world
     * axes rebased on {@link RenderOrigin}, so the camera sits within a
     * {@link RenderOrigin#GRID}-block cell of the coordinate origin however far
     * from spawn the player has walked.
     *
     * <p>Geometry drawn through this matrix must be in render space too (mesh
     * origin buffers are baked there; model matrices come from
     * {@link RenderOrigin#modelAt}). Anything that genuinely needs world space —
     * picking against world coordinates, say — wants
     * {@link #getAbsoluteViewMatrix()} instead.
     */
    public Matrix4f getViewMatrix() {
        return matrix(getRenderPosition(new Vector3f()), true);
    }

    /**
     * The view matrix in absolute world coordinates — the pre-rebase form.
     * Loses precision far from spawn (that is the whole reason
     * {@link #getViewMatrix()} exists), so use it only where the consumer works
     * in world coordinates and the error is provably harmless.
     */
    public Matrix4f getAbsoluteViewMatrix() {
        return matrix(new Vector3f().set(getPosition()), false);
    }

    private Matrix4f matrix(Vector3f eye, boolean shaken) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(64);
            PlayerAbi.sbg_camera_matrix(self, s.floats(eye.x, eye.y, eye.z), shaken ? 1 : 0, out);
            // JOML multiplies a matrix by what it knows of it.
            return new Matrix4f().set(out.toArray(ValueLayout.JAVA_FLOAT)).assume(Matrix4f.PROPERTY_AFFINE | Matrix4f.PROPERTY_ORTHONORMAL);
        }
    }

    /**
     * Sets the view-only shake (degrees, view-space yaw/pitch/roll) that {@link #getViewMatrix()}
     * rotates the picture by — the hurt jolt ({@code DamageFeedback}). It never touches the Euler
     * angles or the basis vectors, so aiming, block targeting, audio and movement stay steady;
     * frustum culling reads the shaken view matrix, so it stays consistent with what is drawn.
     * Ignored while a cinematic owns the view.
     */
    public void setViewShake(float yawDeg, float pitchDeg, float rollDeg) {
        PlayerAbi.sbg_camera_shake(self, yawDeg, pitchDeg, rollDeg);
    }

    /**
     * The camera position in render space — where {@link #getViewMatrix()} puts
     * the eye, which is the scripted eye while a cinematic is running.
     */
    public Vector3f getRenderPosition(Vector3f dest) {
        return RenderOrigin.toRender(getPosition(), dest);
    }

    /** Processes input received from a mouse input system; a scripted shot ignores it. */
    public void processMouseMovement(float xOffset, float yOffset) {
        PlayerAbi.sbg_camera_turn(self, xOffset, yOffset);
        own.read();
    }

    /** Sets the camera position. */
    public void setPosition(double x, double y, double z) {
        sbg_view.set_x(own.view, x);
        sbg_view.set_y(own.view, y);
        sbg_view.set_z(own.view, z);
        own.position.set(x, y, z);
    }

    /** Gets the camera position. */
    public Vector3d getPosition() { return current().position; }

    /** Gets the camera's front vector. */
    public Vector3f getFront() { return current().front; }

    /** Where the player looks (from the yaw/pitch), even while a scripted shot owns the view. */
    public Vector3f getLookFront() { return own.front; }

    /** Gets the camera's up vector. */
    public Vector3f getUp() { return current().up; }

    /** Gets the camera's right vector. */
    public Vector3f getRight() { return current().right; }

    /**
     * Horizontal direction the movement keys ask for, seen from here: normalized, or the zero
     * vector when no movement keys are held or the inputs cancel out.
     */
    Vector3f heading(boolean forward, boolean backward, boolean left, boolean right) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(12);
            PlayerAbi.sbg_camera_heading(self, keys(forward, backward, left, right), out);
            return new Vector3f(out.get(ValueLayout.JAVA_FLOAT, 0), out.get(ValueLayout.JAVA_FLOAT, 4), out.get(ValueLayout.JAVA_FLOAT, 8));
        }
    }

    /** {@code SBG_KEY_*} of the keys that lead somewhere. */
    public static int keys(boolean forward, boolean backward, boolean left, boolean right) {
        return (forward ? PlayerAbi.SBG_KEY_FORWARD : 0) | (backward ? PlayerAbi.SBG_KEY_BACKWARD : 0) | (left ? PlayerAbi.SBG_KEY_LEFT : 0)
                | (right ? PlayerAbi.SBG_KEY_RIGHT : 0);
    }

    /**
     * Takes the camera over for a scripted shot. While active, {@link #getViewMatrix()},
     * {@link #getPosition()} and the basis vectors answer from this eye/target/roll and mouse
     * look is ignored. The player-driven position and Euler angles are not modified, so
     * {@link #clearCinematicView()} restores the normal view exactly.
     *
     * @param eye     world-space camera position
     * @param target  world-space look-at point (must differ from {@code eye})
     * @param rollDeg roll about the view axis in degrees (0 = level horizon)
     */
    public void setCinematicView(Vector3dc eye, Vector3dc target, float rollDeg) {
        try (Scratch s = Scratch.open()) {
            PlayerAbi.sbg_camera_shoot(self, s.point(eye), s.point(target), rollDeg);
        }
        scene.read();
    }

    /** Ends a scripted shot; the player-driven camera state resumes unchanged. */
    public void clearCinematicView() {
        sbg_camera.set_cinematic(self, 0);
    }

    /** True while a scripted shot owns the view. */
    public boolean isCinematicActive() { return sbg_camera.get_cinematic(self) != 0; }

    /** Resets the camera to default orientation for a new world. */
    public void reset() {
        PlayerAbi.sbg_camera_reset(self);
        own.read();
    }

    /** Gets the camera's yaw angle in degrees. */
    public float getYaw() { return sbg_camera.get_yaw(self); }

    /** Gets the camera's pitch angle in degrees. */
    public float getPitch() { return sbg_camera.get_pitch(self); }

    /** Sets the camera's yaw angle. */
    public void setYaw(float yaw) { look(yaw, getPitch()); }

    /** Sets the camera's pitch angle. */
    public void setPitch(float pitch) { look(getYaw(), pitch); }

    private void look(float yaw, float pitch) {
        PlayerAbi.sbg_camera_look(self, yaw, pitch);
        own.read();
    }
}
