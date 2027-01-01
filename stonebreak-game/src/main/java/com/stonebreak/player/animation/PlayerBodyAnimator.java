package com.stonebreak.player.animation;

import com.openmason.engine.cenda.NativeApi;
import com.openmason.engine.rendering.model.draw.ModelAppearance;
import com.openmason.engine.rig.JointPalette;
import com.stonebreak.abi.FiguresAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.mobs.sbe.Bodies;
import com.stonebreak.mobs.sbe.BodyGraph;

import java.lang.foreign.MemorySegment;

/**
 * One player-shaped body's animation (#457): libstonebreak's ({@code sbg_player_body_create}, {@code stonebreak/figures.h}), evaluated ONCE per
 * update into a MODEL-SPACE palette. Every pass that draws the body - the main draw, shadow cascades, torch faces, wireframe, socket attachments -
 * reads {@link #palette()} and supplies the body's base matrix ({@code T(position) Ry(yaw) S(scale)}) as the draw's model transform, so they all show
 * the same pose.
 *
 * <p><b>Update rate</b> (Unreal's Update Rate Optimization): {@link #update} with {@code interval} n evaluates every
 * n-th call with the time gathered since the last evaluation; between evaluations the body keeps its last pose while
 * its base matrix still moves with it. {@link #intervalFor} picks n from the distance to the camera. Thread-confined: the thread that updates it.
 */
public final class PlayerBodyAnimator implements AutoCloseable {

    /** What the body's animation emits during an update. */
    public interface Events {
        /** A foot landed (grounded, out of water). */
        void footstep();

        /** A clip notify other than a footstep: the asset event of that name. */
        default void event(String name) {
        }

        Events NONE = new Events() {
            @Override
            public void footstep() {
            }
        };
    }

    /** How long the punch loops keep playing after a swing ends, seconds. */
    public static final float ACTION_HOLD_SECONDS = FiguresAbi.SBG_PUNCH_HOLD_SECONDS;
    /** One swing / action drives the graph's punch for at most this long, seconds. */
    public static final float PUNCH_SECONDS = FiguresAbi.SBG_PUNCH_SECONDS;
    /** A swing started within this many seconds of the last one continues its combo (the other fist punches). */
    public static final float COMBO_SECONDS = FiguresAbi.SBG_COMBO_SECONDS;

    private final PlayerAnimationSet set;
    private final MemorySegment body;
    private final BodyGraph graph;
    private final int joints;
    private final JointPalette palette = new JointPalette();
    /**
     * What every pass draws the body with besides its palette (engine {@code ModelAppearance}): the graph's MORPH
     * weights (shape keys, OpenMason #171; read back after each evaluate when the model has any) and the HIDDEN
     * vertex groups (OpenMason #172: the skin a worn garment covers, {@link #setHiddenGroups}).
     */
    private final ModelAppearance appearance = new ModelAppearance();
    /** One weight per morph channel of the body's rig; null when it has none. */
    private final float[] morphWeights;
    private boolean posed;

    public PlayerBodyAnimator(PlayerAnimationSet set) {
        this(set, true);
    }

    /** {@code bindClips} false: the graph over the rest pose, where only its modifiers move joints (tests of the head look). */
    public PlayerBodyAnimator(PlayerAnimationSet set, boolean bindClips) {
        this.set = set;
        this.body = Bodies.owned(FiguresAbi.sbg_player_body_create(set.handle(), bindClips ? 0 : 1));
        this.joints = set.rig().jointCount();
        this.graph = new BodyGraph(body, joints);
        palette.ensureCapacity(joints);
        this.morphWeights = Bodies.morphRoom(body);
        appearance.setMorphWeights(morphWeights);
    }

    /** The player character's body. */
    public static PlayerBodyAnimator player() {
        return new PlayerBodyAnimator(PlayerAnimationSet.player());
    }

    /** Update interval for a body {@code distanceSq} blocks² from the camera: 1 near, up to 4 far. */
    public static int intervalFor(double distanceSq) {
        return FiguresAbi.sbg_body_interval(distanceSq);
    }

    /** {@link #update(float, PlayerPoseInputs, int, Events)} every call. */
    public boolean update(float dt, PlayerPoseInputs in, Events events) {
        return update(dt, in, 1, events);
    }

    /**
     * Advances the body by {@code dt} seconds with this frame's inputs; evaluates the graph when {@code interval}
     * calls have gathered (always on the first). Returns whether it evaluated.
     */
    public boolean update(float dt, PlayerPoseInputs in, int interval, Events events) {
        int did = GameLibrary.check(FiguresAbi.sbg_player_body_update(body, dt, in.write(), interval, palette.nativeSkin(), palette.nativeWorld()));
        if ((did & FiguresAbi.SBG_BODY_POSED) == 0) return false;
        palette.nativeWritten(joints);
        Bodies.morphs(body, morphWeights);
        posed = true;
        for (int i = 0; ; i++) {
            MemorySegment event = FiguresAbi.sbg_body_event(body, i);
            if (event.equals(MemorySegment.NULL)) break;
            events.event(NativeApi.text(event));
        }
        if ((did & FiguresAbi.SBG_BODY_STEPPED) != 0) events.footstep();
        return true;
    }

    /** {@code sbg_body*}. */
    MemorySegment handle() { return body; }

    int joints() { return joints; }

    /** The last evaluated pose, model space (draws supply the base matrix). */
    public JointPalette palette() { return palette; }

    /**
     * The body's per-draw appearance: morph weights of the last evaluate (null array = the model's defaults) and the
     * hidden vertex groups. Every pass that draws {@link #palette()} passes it on, so shadows and wireframes match.
     */
    public ModelAppearance appearance() { return appearance; }

    /** The last evaluate's morph weights (one per channel; do not modify), or null when the body has no shape keys. */
    public float[] morphWeights() { return morphWeights; }

    /**
     * Hides the triangles wholly inside these vertex groups in every pass (OpenMason #172; e.g.
     * {@link com.stonebreak.player.appearance.CoveredSkin#groupsFor} of the worn garments). Unknown groups (a model
     * without them) change nothing; null / empty shows everything. Resolved to draw ranges once per change.
     */
    public void setHiddenGroups(java.util.Collection<String> groups) { appearance.setHiddenGroups(groups); }

    /** Whether the body has been posed at least once. */
    public boolean posed() { return posed; }

    public PlayerAnimationSet set() { return set; }

    /** Its graph (debugging, tests). */
    public BodyGraph instance() { return graph; }

    @Override
    public void close() {
        FiguresAbi.sbg_body_close(body);
    }
}
