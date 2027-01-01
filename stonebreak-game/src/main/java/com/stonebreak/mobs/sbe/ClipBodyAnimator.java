package com.stonebreak.mobs.sbe;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.rig.JointPalette;
import com.stonebreak.abi.FiguresAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.Figures;

import java.lang.foreign.MemorySegment;

/**
 * The body of a mob posed by named clips whose clips run into each other instead of cutting: libstonebreak's ({@code sbg_clip_body_create},
 * {@code stonebreak/figures.h}). Evaluated once per update into a model-space palette that every pass draws, like {@link MobBodyAnimator}'s.
 *
 * <p>Thread-confined: the thread that updates it (the client's entity update). Close it when the mob goes.
 */
public final class ClipBodyAnimator implements AutoCloseable {

    private final MemorySegment body;
    private final int joints;
    private final JointPalette palette = new JointPalette();
    private boolean posed;

    /** @param fadeSeconds how long one clip takes to become the next */
    public ClipBodyAnimator(EntityAsset asset, String variantName, float fadeSeconds) {
        try (Scratch s = Scratch.open()) {
            MemorySegment look = s.of(variantName);
            body = Bodies.owned(FiguresAbi.sbg_clip_body_create(Figures.of(asset), look, fadeSeconds));
            joints = GameLibrary.check(FiguresAbi.sbg_figure_joints(Figures.of(asset), look));
        }
        palette.ensureCapacity(joints);
    }

    /** Advances by {@code dt} seconds to {@code clipTime} in the clip of {@code stateName} (none: at rest). */
    public void update(float dt, String stateName, float clipTime) {
        try (Scratch s = Scratch.open()) {
            GameLibrary.check(FiguresAbi.sbg_clip_body_update(body, dt, s.of(stateName), clipTime, palette.nativeSkin(), palette.nativeWorld()));
        }
        palette.nativeWritten(joints);
        posed = true;
    }

    /** The last pose, model space (draws supply the base matrix); null before the first. */
    public JointPalette palette() {
        return posed ? palette : null;
    }

    @Override
    public void close() {
        FiguresAbi.sbg_body_close(body);
    }
}
