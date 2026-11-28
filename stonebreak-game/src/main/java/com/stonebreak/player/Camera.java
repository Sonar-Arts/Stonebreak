package com.stonebreak.player;

import com.openmason.engine.rendering.RenderOrigin;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

/**
 * Camera class for the player's view.
 */
public class Camera {
    
    // Default camera values
    private static final float YAW = -90.0f;
    private static final float PITCH = 0.0f;
    private static final float MAX_PITCH = 89.0f;
    
    // Camera attributes
    private final Vector3d position;
    private final Vector3f front;
    private Vector3f up;
    private Vector3f right;
    private final Vector3f worldUp;
    
    // Euler angles
    private float yaw;
    private float pitch;

    // Cinematic override (battle camera). While active the camera answers from an explicit
    // eye/target/roll instead of the player-driven position + Euler angles; the player-driven
    // state is left untouched so clearing the override restores first/third person exactly.
    private boolean cinematicActive;
    private final Vector3d cinematicEye = new Vector3d();
    private final Vector3f cinematicFront = new Vector3f(0.0f, 0.0f, -1.0f);
    private final Vector3f cinematicUp = new Vector3f(0.0f, 1.0f, 0.0f);
    private final Vector3f cinematicRight = new Vector3f(1.0f, 0.0f, 0.0f);

    // View-only shake (degrees), see setViewShake.
    private float shakeYaw;
    private float shakePitch;
    private float shakeRoll;

    /**
     * Creates a camera with default values.
     */
    public Camera() {
        this.position = new Vector3d();
        this.worldUp = new Vector3f(0.0f, 1.0f, 0.0f);
        this.yaw = YAW;
        this.pitch = PITCH;
        this.front = new Vector3f(0.0f, 0.0f, -1.0f);
        this.up = new Vector3f(0.0f, 1.0f, 0.0f);
        this.right = new Vector3f(1.0f, 0.0f, 0.0f);
        updateCameraVectors();
    }
    
    /**
     * Creates a camera with specified parameters.
     */
    public Camera(Vector3dc position, Vector3f up, float yaw, float pitch) {
        this.position = new Vector3d(position);
        this.worldUp = up;
        this.yaw = yaw;
        this.pitch = pitch;
        this.front = new Vector3f(0.0f, 0.0f, -1.0f);
        updateCameraVectors();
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
        Vector3f eye = getRenderPosition(new Vector3f());
        Vector3f target = eye.add(getFront(), new Vector3f());
        return applyShake(new Matrix4f()).lookAt(eye, target, getUp());
    }

    /**
     * Sets the view-only shake (degrees, view-space yaw/pitch/roll) that {@link #getViewMatrix()}
     * rotates the picture by — the hurt jolt ({@code DamageFeedback}). It never touches the Euler
     * angles or the basis vectors, so aiming, block targeting, audio and movement stay steady;
     * frustum culling reads the shaken view matrix, so it stays consistent with what is drawn.
     * Ignored while a cinematic owns the view.
     */
    public void setViewShake(float yawDeg, float pitchDeg, float rollDeg) {
        this.shakeYaw = finiteOr0(yawDeg);
        this.shakePitch = finiteOr0(pitchDeg);
        this.shakeRoll = finiteOr0(rollDeg);
    }

    /** {@code m} times the view-space shake rotation (identity when there is none). */
    private Matrix4f applyShake(Matrix4f m) {
        if (cinematicActive || (shakeYaw == 0f && shakePitch == 0f && shakeRoll == 0f)) {
            return m;
        }
        return m.rotateZ((float) Math.toRadians(shakeRoll))
                .rotateX((float) Math.toRadians(-shakePitch))
                .rotateY((float) Math.toRadians(shakeYaw));
    }

    private static float finiteOr0(float v) {
        return Float.isFinite(v) ? v : 0f;
    }

    /**
     * The view matrix in absolute world coordinates — the pre-rebase form.
     * Loses precision far from spawn (that is the whole reason
     * {@link #getViewMatrix()} exists), so use it only where the consumer works
     * in world coordinates and the error is provably harmless.
     */
    public Matrix4f getAbsoluteViewMatrix() {
        Vector3f eye = new Vector3f().set(getPosition());
        Vector3f target = new Vector3f(eye).add(getFront());
        return new Matrix4f().lookAt(eye, target, getUp());
    }

    /**
     * The camera position in render space — where {@link #getViewMatrix()} puts
     * the eye, which is the scripted eye while a cinematic is running.
     */
    public Vector3f getRenderPosition(Vector3f dest) {
        return RenderOrigin.toRender(getPosition(), dest);
    }
    
    /**
     * Processes input received from a mouse input system.
     */
    public void processMouseMovement(float xOffset, float yOffset) {
        if (cinematicActive) return; // scripted camera: mouse look is ignored
        yaw += xOffset;
        pitch += yOffset;
        
        // Constrain pitch
        if (pitch > MAX_PITCH) {
            pitch = MAX_PITCH;
        } else if (pitch < -MAX_PITCH) {
            pitch = -MAX_PITCH;
        }
        
        // Update front, right and up vectors using the updated Euler angles
        updateCameraVectors();
    }
    
    /**
     * Calculates the front, right and up vectors from the camera's Euler angles.
     */
    private void updateCameraVectors() {
        // Calculate the new front vector
        front.x = (float) (Math.cos(Math.toRadians(yaw)) * Math.cos(Math.toRadians(pitch)));
        front.y = (float) Math.sin(Math.toRadians(pitch));
        front.z = (float) (Math.sin(Math.toRadians(yaw)) * Math.cos(Math.toRadians(pitch)));
        front.normalize();
        
        // Recalculate the right vector
        front.cross(worldUp, right);
        right.normalize();
        
        // Recalculate the up vector
        right.cross(front, up);
        up.normalize();
    }
    
    /**
     * Sets the camera position.
     */
    public void setPosition(double x, double y, double z) {
        position.set(x, y, z);
    }
    
    /**
     * Gets the camera position.
     */
    public Vector3d getPosition() {
        return cinematicActive ? cinematicEye : position;
    }
    
    /**
     * Gets the camera's front vector.
     */
    public Vector3f getFront() {
        return cinematicActive ? cinematicFront : front;
    }

    /** Where the player looks (from the yaw/pitch), even while a scripted shot owns the view. */
    public Vector3f getLookFront() {
        return front;
    }
    
    /**
     * Gets the camera's up vector.
     */
    public Vector3f getUp() {
        return cinematicActive ? cinematicUp : up;
    }
    
    /**
     * Gets the camera's right vector.
     */
    public Vector3f getRight() {
        return cinematicActive ? cinematicRight : right;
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
        Vector3f f = new Vector3f(
                (float) (target.x() - eye.x()), (float) (target.y() - eye.y()), (float) (target.z() - eye.z()));
        if (f.lengthSquared() < 1.0e-10f) {
            f.set(cinematicFront); // degenerate request: keep the previous direction
        }
        f.normalize();
        Vector3f r = new Vector3f(f).cross(worldUp);
        if (r.lengthSquared() < 1.0e-8f) {
            r.set(1.0f, 0.0f, 0.0f); // looking straight up/down: pick a stable right axis
        }
        r.normalize();
        Vector3f u = new Vector3f(r).cross(f).normalize();
        if (rollDeg != 0.0f) {
            float a = (float) Math.toRadians(rollDeg);
            r.rotateAxis(a, f.x, f.y, f.z);
            u.rotateAxis(a, f.x, f.y, f.z);
        }
        cinematicEye.set(eye);
        cinematicFront.set(f);
        cinematicRight.set(r);
        cinematicUp.set(u);
        cinematicActive = true;
    }

    /** Ends a scripted shot; the player-driven camera state resumes unchanged. */
    public void clearCinematicView() {
        cinematicActive = false;
    }

    /** True while a scripted shot owns the view. */
    public boolean isCinematicActive() {
        return cinematicActive;
    }

    /**
     * Resets the camera to default orientation for a new world.
     */
    public void reset() {
        this.yaw = YAW;
        this.pitch = PITCH;
        this.front.set(0.0f, 0.0f, -1.0f);
        this.shakeYaw = this.shakePitch = this.shakeRoll = 0f;
        updateCameraVectors();
    }
    
    /**
     * Gets the camera's yaw angle in degrees.
     */
    public float getYaw() {
        return yaw;
    }
    
    /**
     * Gets the camera's pitch angle in degrees.
     */
    public float getPitch() {
        return pitch;
    }
    
    /**
     * Sets the camera's yaw angle.
     */
    public void setYaw(float yaw) {
        this.yaw = yaw;
        updateCameraVectors();
    }
    
    /**
     * Sets the camera's pitch angle.
     */
    public void setPitch(float pitch) {
        this.pitch = Math.max(-MAX_PITCH, Math.min(MAX_PITCH, pitch));
        updateCameraVectors();
    }
}
