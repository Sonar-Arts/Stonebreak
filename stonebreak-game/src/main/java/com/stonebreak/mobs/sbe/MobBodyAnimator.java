package com.stonebreak.mobs.sbe;

import com.openmason.engine.rendering.model.draw.ModelAppearance;
import com.openmason.engine.rig.JointPalette;
import com.stonebreak.abi.FiguresAbi;
import com.stonebreak.abi.FiguresAbi.sbg_mob_step;
import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.mobs.entities.ai.MobBehaviorState;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * One graph-animated mob's body (#460): libstonebreak's ({@code sbg_mob_body_create}, {@code stonebreak/figures.h}), a graph of its type's
 * {@link MobAnimationSet}, evaluated once per update into a MODEL-SPACE palette that every pass (figure, shadow casters, wireframe, socket items)
 * draws with the mob's base matrix - as {@code PlayerBodyAnimator} does for player bodies.
 *
 * <p>Its inputs are all replicated, so a client shadow poses as the server's mob moves: the ground speed (from the interpolated displacement) and the
 * behaviour state.
 *
 * <p>Thread-confined: the thread that updates it (the client's entity update). Close it when the mob goes.
 */
public final class MobBodyAnimator implements AutoCloseable {

    private final MemorySegment body;
    private final MemorySegment step = sbg_mob_step.allocate(Arena.ofAuto());
    private final BodyGraph graph;
    private final int joints;
    private final JointPalette palette = new JointPalette();
    /** Morph weights (shape keys, OpenMason #171) read back after each evaluate, and hidden groups; every pass. */
    private final ModelAppearance appearance = new ModelAppearance();
    private final float[] morphWeights;
    private boolean posed;

    public MobBodyAnimator(MobAnimationSet set) {
        body = Bodies.owned(FiguresAbi.sbg_mob_body_create(set.handle()));
        joints = set.rig().jointCount();
        graph = new BodyGraph(body, joints);
        palette.ensureCapacity(joints);
        morphWeights = Bodies.morphRoom(body);
        appearance.setMorphWeights(morphWeights);
    }

    /**
     * Advances the body by {@code dt} seconds.
     *
     * @param groundSpeed horizontal speed, blocks per second
     * @param moveSpeed   the mob's base move speed, blocks per second (its walk/run paces are multiples of it)
     * @param bodyScale   the mob's model scale (model units -> blocks)
     */
    public void update(float dt, float groundSpeed, float moveSpeed, float bodyScale, MobBehaviorState behavior,
                       boolean inWater) {
        sbg_mob_step.set_seconds(step, dt);
        sbg_mob_step.set_ground_speed(step, groundSpeed);
        sbg_mob_step.set_move_speed(step, moveSpeed);
        sbg_mob_step.set_body_scale(step, bodyScale);
        sbg_mob_step.set_behaviour(step, behavior == null ? GameAbi.SBG_NONE : behavior.ordinal());
        sbg_mob_step.set_in_water(step, inWater ? 1 : 0);
        GameLibrary.check(FiguresAbi.sbg_mob_body_update(body, step, palette.nativeSkin(), palette.nativeWorld()));
        palette.nativeWritten(joints);
        Bodies.morphs(body, morphWeights);
        posed = true;
    }

    /** The last evaluated pose, model space (draws supply the base matrix). */
    public JointPalette palette() { return palette; }

    /** The body's per-draw appearance (morph weights of the last evaluate, hidden vertex groups). */
    public ModelAppearance appearance() { return appearance; }

    /** Whether the body has been posed at least once. */
    public boolean posed() { return posed; }

    /** Its graph (debugging, tests). */
    public BodyGraph instance() { return graph; }

    /** The last speed parameter and gait rate handed to the graph (debugging, tests). */
    public float lastSpeedParam() { return gait(0); }

    public float lastGaitRate() { return gait(1); }

    private float gait(int which) {
        try (Scratch s = Scratch.open()) {
            MemorySegment both = s.bytes(8);
            GameLibrary.check(FiguresAbi.sbg_mob_body_gait(body, both));
            return both.getAtIndex(ValueLayout.JAVA_FLOAT, which);
        }
    }

    @Override
    public void close() {
        FiguresAbi.sbg_body_close(body);
    }
}
