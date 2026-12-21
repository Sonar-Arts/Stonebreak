package com.stonebreak.mobs.sbe;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.format.oma.ParsedAnimClip;
import com.openmason.engine.rig.Inertializer;
import com.openmason.engine.rig.JointPalette;
import com.openmason.engine.rig.PoseProgram;
import com.openmason.engine.rig.PoseWorkspace;
import com.openmason.engine.rig.Rig;
import com.openmason.engine.rig.RigPoser;

import java.util.Objects;

/**
 * The body of a mob posed by named clips whose clips run into each other instead of cutting: at a change
 * of clip, the pose it was in and the way it was moving fade into the new clip. Joints only one of the
 * two clips keys go to or from rest the same way. Evaluated once per update into a model-space palette
 * that every pass draws, like {@link MobBodyAnimator}'s.
 *
 * <p>Thread-confined: the thread that updates it (the client's entity update). Close it when the mob goes.
 */
public final class ClipBodyAnimator implements AutoCloseable {

    private final EntityAsset asset;
    private final float fadeSeconds;
    private final PoseWorkspace workspace;
    private final Inertializer inertializer;
    private final PoseProgram program = new PoseProgram();
    private final JointPalette palette = new JointPalette();

    private String state;
    private boolean posed;

    /** @param fadeSeconds how long one clip takes to become the next */
    public ClipBodyAnimator(EntityAsset asset, String variantName, float fadeSeconds) {
        this.asset = asset;
        this.fadeSeconds = fadeSeconds;
        Rig rig = asset.geometryFor(variantName).rig().rig();
        this.workspace = PoseWorkspace.create(rig, 1);
        this.inertializer = Inertializer.create(rig);
    }

    /** Advances by {@code dt} seconds to {@code clipTime} in the clip of {@code stateName} (none: at rest). */
    public void update(float dt, String stateName, float clipTime) {
        if (posed && !Objects.equals(stateName, state)) {
            inertializer.request(fadeSeconds);
        }
        state = stateName;
        ParsedAnimClip clip = asset.clipFor(stateName);
        program.clear();
        if (clip != null) {
            program.sample(0, clip, clipTime, PoseProgram.DRIVE_ALL);
        } else {
            program.rest(0);
        }
        program.inertialize(0, inertializer, Math.max(0f, dt));
        RigPoser.local().clearExtras().evaluate(workspace, program, 0, null, palette);
        posed = true;
    }

    /** The last pose, model space (draws supply the base matrix); null before the first. */
    public JointPalette palette() {
        return posed ? palette : null;
    }

    @Override
    public void close() {
        inertializer.close();
        workspace.close();
    }
}
