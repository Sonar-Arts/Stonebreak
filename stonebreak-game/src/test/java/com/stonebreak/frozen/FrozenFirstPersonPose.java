package com.stonebreak.frozen;

import com.openmason.engine.animgraph.AnimGraphInstance;
import com.openmason.engine.rig.JointPalette;
import com.openmason.engine.rig.RigPoser;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * The local player's first-person pose this frame (#462): the player body's {@code fp_*} view layer, which keys the
 * torso at rest, so the arms are authored around the character's rest eyes looking down -Z - camera space. Anchoring
 * that eye on the camera ({@code inverse(view) . T(-eye)}) is the old first-person arm's placement: the arms follow the
 * look, pitch included. GL-free; computed once per frame before anything reads it (lights, the rod line, the staff).
 *
 * <ul>
 *   <li>{@link #truePalette()}: the arms where they really are (render space) - item points (the torch light, the
 *   fishing line, staff bolts) leave from here.</li>
 *   <li>{@link #drawPalette()} + {@link #projection()}: the same pose through {@link FrozenFirstPersonView} (own 70 degree
 *   lens, the depth slab, the pull toward the eye; everything but the arms collapsed) - what the arms and the held
 *   object are drawn with, never clipping into a wall.</li>
 * </ul>
 */
public final class FrozenFirstPersonPose implements AutoCloseable {

    private final FrozenPlayerAnimationSet set;
    private final FrozenFirstPersonView view;
    private final Vector3f eyeRest = new Vector3f();
    private final JointPalette truePalette = new JointPalette();
    private final Matrix4f trueBase = new Matrix4f();
    private final Matrix4f scratch = new Matrix4f();
    private final Matrix4f drawScratch = new Matrix4f();
    /** The held object's mount on the first-person hands (kept apart from the body's own mounts). */
    private final FrozenBodyMounts mounts = new FrozenBodyMounts();
    private FrozenPlayerBodyAnimator body;
    private boolean valid;

    /** Whether {@code set}'s character can be seen in first person (its graph and every {@code fp_*} clip). */
    public static boolean available(FrozenPlayerAnimationSet set) {
        return set != null && FrozenFirstPersonView.ready(set);
    }

    public FrozenFirstPersonPose(FrozenPlayerAnimationSet set) {
        this.set = set;
        this.view = new FrozenFirstPersonView(set);
        JointPalette rest = RigPoser.local().poseLocals(set.rig(), null, null, new JointPalette());
        set.character().eyesPoint(set.rig(), rest, eyeRest);
    }

    /**
     * Poses this frame's first person from {@code body} (posed, its {@code firstPerson} input 1) for the camera
     * {@code viewMatrix} and the world projection. Leaves {@link #valid()} false when the body is not posed yet.
     */
    public void update(FrozenPlayerBodyAnimator body, Matrix4f viewMatrix, Matrix4f worldProjection) {
        this.body = body;
        valid = body != null && body.posed();
        if (!valid) return;
        viewMatrix.invert(trueBase).translate(-eyeRest.x, -eyeRest.y, -eyeRest.z);
        body.instance().composeView(AnimGraphInstance.VIEW_FIRST_PERSON, scratch.set(trueBase), truePalette);
        view.compose(body, trueBase, viewMatrix, worldProjection);
    }

    /** Marks the pose stale (third person, no world): nothing first-person is drawn or read until the next update. */
    public void invalidate() {
        valid = false;
    }

    public boolean valid() {
        return valid;
    }

    /** The arms where they are, render space (the palette carries the placement: draw / read with an identity base). */
    public JointPalette truePalette() {
        return truePalette;
    }

    /** The arms as drawn: through the first-person lens and pull, everything else collapsed. */
    public JointPalette drawPalette() {
        return view.palette();
    }

    /** The first-person projection {@link #drawPalette()} is drawn with. */
    public Matrix4f projection() {
        return view.projection();
    }

    /**
     * The projection that draws a TRUE render-space point (the {@link #truePalette()} hands), with the camera
     * {@code viewMatrix}, where the arms are drawn - {@code projection . view . pull . inverse(view)}, the pull being a
     * scale about the eye - into {@code dest}. An effect simulated at the true hand (the gust on the palm) drawn with
     * it lands on the drawn hand, in the arms' depth slab, so the fingers in front still cover it.
     */
    public Matrix4f trueToDrawn(Matrix4fc viewMatrix, Matrix4f dest) {
        Matrix4f inverseView = viewMatrix.invertAffine(drawScratch);
        return dest.set(view.projection()).mul(viewMatrix).mul(view.pull()).mul(inverseView);
    }

    /** The rest eye the clips are authored around (model space). */
    public Vector3fc eyeRest() {
        return eyeRest;
    }

    /** The posed body this frame (its appearance: morphs, covered skin). Null before the first update. */
    public FrozenPlayerBodyAnimator body() {
        return body;
    }

    public FrozenPlayerAnimationSet set() {
        return set;
    }

    /** The mounts the held object hangs on in first person. */
    public FrozenBodyMounts mounts() {
        return mounts;
    }

    @Override
    public void close() {
        view.close();
    }
}
