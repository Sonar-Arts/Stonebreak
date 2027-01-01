package com.stonebreak.player.animation;

import com.openmason.engine.rig.JointPalette;
import com.stonebreak.abi.FiguresAbi;
import com.stonebreak.abi.FiguresAbi.sbg_first_person_view;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.mobs.sbe.NativeMatrices;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * The player character seen by its owner in first person (#458 plumbing for #462; OpenMason #161, Unreal 5.5's
 * first-person rendering): ONE character, three views. libstonebreak's ({@code sbg_first_person}, {@code stonebreak/figures.h}). Per frame, after the
 * body was posed:
 * <ol>
 *   <li>{@link #camera}: the eye point (the {@code eyes} socket, else the eye / head roles) through the head-bob
 *       stabilizer - the camera position; the look rotation stays the player's own.</li>
 *   <li>{@link #compose}: the first-person projection (own FOV, depth slab: never clips into a wall) and the
 *       first-person palette (the body plus the graph's {@code "view": "firstPerson"} layer, everything but the arms
 *       hidden), placed with the projection's pull.</li>
 * </ol>
 * The world-space body ({@link PlayerBodyAnimator#palette()}) still draws every shadow. Nothing here draws.
 */
public final class FirstPersonView implements AutoCloseable {

    /** The first-person FOV (vertical degrees): the arms keep their size whatever the world FOV. */
    public static final float FOV_DEGREES = FiguresAbi.SBG_FIRST_PERSON_LENS;

    private final Arena arena = Arena.ofAuto();
    private final MemorySegment view;
    private final MemorySegment state = sbg_first_person_view.allocate(arena);
    private final int joints;

    private final JointPalette firstPerson = new JointPalette();
    private final Matrix4f firstPersonProjection = new Matrix4f();
    private final Matrix4f pull = new Matrix4f();
    private final Vector3f eyeRest = new Vector3f();
    private final Vector3f camera = new Vector3f();

    /** A view over {@code set}'s character. */
    public FirstPersonView(PlayerAnimationSet set) {
        MemorySegment made = FiguresAbi.sbg_first_person_create(set.handle());
        if (made.equals(MemorySegment.NULL)) throw new IllegalArgumentException(GameLibrary.error());
        view = made.reinterpret(arena, FiguresAbi::sbg_first_person_destroy);
        joints = set.rig().jointCount();
        firstPerson.ensureCapacity(joints);
        read();
    }

    /**
     * Whether first person can be drawn from {@code set}'s character: its graph has a first-person view layer and
     * every first-person slot ({@code fp_*}) has a clip.
     */
    public static boolean ready(PlayerAnimationSet set) {
        return set.firstPerson();
    }

    private void read() {
        GameLibrary.check(FiguresAbi.sbg_first_person_get(view, state));
        NativeMatrices.read(state, sbg_first_person_view.projection, firstPersonProjection);
        NativeMatrices.read(state, sbg_first_person_view.pull, pull);
        eyeRest.set(sbg_first_person_view.get_eyes(state, 0), sbg_first_person_view.get_eyes(state, 1), sbg_first_person_view.get_eyes(state, 2));
    }

    /**
     * The camera position this frame: the posed body's eye point (body base {@code base}) through the stabilizer,
     * {@code dt} seconds after the last call. Valid until the next call.
     */
    public Vector3f camera(PlayerBodyAnimator body, Matrix4fc base, float dt) {
        try (Scratch s = Scratch.open()) {
            MemorySegment at = s.bytes(12);
            GameLibrary.check(FiguresAbi.sbg_first_person_camera(view, body.palette().nativeSkin(), body.palette().nativeWorld(), NativeMatrices.known(s, base), dt, at));
            return camera.set(at.get(ValueLayout.JAVA_FLOAT, 0), at.get(ValueLayout.JAVA_FLOAT, 4), at.get(ValueLayout.JAVA_FLOAT, 8));
        }
    }

    /**
     * The first-person pose for this frame: the projection for the camera {@code view} and the world projection
     * {@code worldProjection} ({@link #projection()}), and the first-person palette ({@link #palette()}: placed with
     * the projection's pull about the eye, everything but the arms hidden; its sockets mount held items in
     * first-person space).
     */
    public void compose(PlayerBodyAnimator body, Matrix4fc base, Matrix4f view, Matrix4f worldProjection) {
        try (Scratch s = Scratch.open()) {
            GameLibrary.check(FiguresAbi.sbg_first_person_compose(this.view, body.handle(), NativeMatrices.known(s, base), NativeMatrices.of(s, view),
                NativeMatrices.of(s, worldProjection), firstPerson.nativeSkin(), firstPerson.nativeWorld()));
        }
        firstPerson.nativeWritten(joints);
        read();
    }

    /** {@link #compose} with the body's rest eyes at the camera; the arms where they really are go to {@code truth}. */
    void update(PlayerBodyAnimator body, Matrix4f view, Matrix4f worldProjection, JointPalette truth) {
        truth.ensureCapacity(joints);
        try (Scratch s = Scratch.open()) {
            GameLibrary.check(FiguresAbi.sbg_first_person_update(this.view, body.handle(), NativeMatrices.known(s, view), NativeMatrices.of(s, worldProjection),
                truth.nativeSkin(), truth.nativeWorld(), firstPerson.nativeSkin(), firstPerson.nativeWorld()));
        }
        truth.nativeWritten(joints);
        firstPerson.nativeWritten(joints);
        read();
    }

    /** See {@link FirstPersonPose#trueToDrawn}. */
    Matrix4f trueToDrawn(Matrix4fc viewMatrix, Matrix4f dest) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(64);
            GameLibrary.check(FiguresAbi.sbg_first_person_to_drawn(view, NativeMatrices.known(s, viewMatrix), out));
            return NativeMatrices.read(out, 0, dest);
        }
    }

    /** The first-person projection {@link #compose} wrote. */
    public Matrix4f projection() {
        return firstPersonProjection;
    }

    /** The pull {@link #compose} wrote: a world-space scale about the eye (the drawn arms = pull x the true arms). */
    public Matrix4f pull() {
        return pull;
    }

    /** The first-person palette {@link #compose} wrote (world space, base and pull included). */
    public JointPalette palette() {
        return firstPerson;
    }

    /** The eye at rest, model space. */
    Vector3f eyeRest() {
        return eyeRest;
    }

    /** For each joint 1 when it is drawn (the arm branches), 0 when it is hidden. */
    public float[] shown() {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(4L * joints);
            GameLibrary.check(FiguresAbi.sbg_first_person_shown(view, out, joints));
            return Scratch.floats(out, joints);
        }
    }

    /** What it holds goes with this object. */
    @Override
    public void close() {
    }
}
