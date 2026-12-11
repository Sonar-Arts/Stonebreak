package com.stonebreak.player.animation;

import com.openmason.engine.animgraph.AnimGraphInstance;
import com.openmason.engine.anim.AnimClipDocument;
import com.openmason.engine.rendering.model.draw.ModelAppearance;
import com.openmason.engine.rig.JointPalette;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * One player-shaped body's animation (#457): a graph instance of its {@link PlayerAnimationSet}, evaluated ONCE per
 * update into a MODEL-SPACE palette ({@code base} = identity). Every pass that draws the body - the main draw,
 * shadow cascades, torch faces, wireframe, socket attachments - reads {@link #palette()} and supplies the body's base
 * matrix ({@code T(position) Ry(yaw) S(scale)}) as the draw's model transform, so they all show the same pose.
 *
 * <p><b>Update rate</b> (Unreal's Update Rate Optimization): {@link #update} with {@code interval} n evaluates every
 * n-th call with the time gathered since the last evaluation; between evaluations the body keeps its last pose while
 * its base matrix still moves with it. A trigger-like input ({@code attacking}) held on any skipped frame is kept, so a
 * short pulse is never missed. {@link #intervalFor} picks n from the distance to the camera.
 *
 * <p><b>Footsteps</b>: a {@link PlayerAnimationSet#FOOTSTEP} notify plants a foot when the clips carry them; until
 * they do, the gait blend's phase does (contact on entering the gait and at every half cycle: both shipped walk/run
 * clips plant alternating feet at phases 0 and 0.5 - the old {@code PlayerGaitClock} rule, now read from the pose the
 * body actually shows). Either way only while grounded and out of water. Every other notify is handed on by name
 * (the asset's FX/sound event of that name). Thread-confined: the thread that updates it.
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

    /** {@code CM_NOTIFY_END} (anim_clip.h): a state notify's end edge. */
    private static final int NOTIFY_END = 2;

    private final PlayerAnimationSet set;
    private final AnimGraphInstance instance;
    private final JointPalette palette = new JointPalette();
    /**
     * What every pass draws the body with besides its palette (engine {@code ModelAppearance}): the graph's MORPH
     * weights (shape keys, OpenMason #171; read back after each evaluate when the model has any) and the HIDDEN
     * vertex groups (OpenMason #172: the skin a worn garment covers, {@link #setHiddenGroups}).
     */
    private final ModelAppearance appearance = new ModelAppearance();
    /** One weight per morph channel of the body's rig; null when it has none. */
    private final float[] morphWeights;
    private final float[] node = new float[3];
    private final Matrix4f scratch = new Matrix4f();
    private final Vector3f origin = new Vector3f();
    private final Vector3f lookDir = new Vector3f();

    /** How far ahead of the head the look target sits, model units. */
    static final float LOOK_DISTANCE = 64f;

    private float pendingDt;
    private int framesSince;
    private boolean attackLatch;
    /** Seconds the punch loop still holds after the last swing ({@link #ACTION_HOLD_SECONDS}). */
    private float holdLeft;
    private boolean holdLatch;

    /**
     * How long the punch loops (third-person {@code attacking}, first-person {@code fp_swing}) keep playing after a swing
     * ends, seconds: a held attack / mining run restarts its swing timer, and the one-frame gap between two swings must
     * not drop a loop back to its right jab (0.08 s covers a frame down to ~12 fps). Short enough that a single press
     * (0.25 s) has let go and blended back (0.12 s) by 0.45 s, before the loops' second punch comes into view (0.46 s).
     * Every body - local and remote - holds alike, from its own {@code attacking} input.
     */
    public static final float ACTION_HOLD_SECONDS = 0.08f;
    /**
     * One swing / action drives the graph's {@code attacking} for at most this long, seconds: one punch of the loops
     * (a single press shows the right jab and lets go before the left punch comes into view, see
     * {@link #ACTION_HOLD_SECONDS}), however long the weapon's swing lasts (unarmed: 0.30 s trained, 0.40 s untrained).
     * The next punch needs the next swing.
     */
    public static final float PUNCH_SECONDS = 0.25f;
    /** A swing started within this many seconds of the last one continues its combo (the other fist punches). */
    public static final float COMBO_SECONDS = 1.2f;
    /**
     * A held object's swing loop (pickaxe chop, sword slash, block swing) plays to the end of its cycle before the
     * body lets go (user 2026-11-29: a single click cut the chop off overhead, then the arms blended back to the carry
     * the long way round, behind the back). Every cycle ends on the carry pose, so the hand-over is seamless.
     */
    private boolean heldLoop;
    private int heldLoopKind;
    private float heldLoopClock;
    private float heldLoopReleaseAt = -1f;
    private boolean lastAttacking;
    private boolean lastParity;
    /** Seconds since the last swing / action started. */
    private float sinceStart = Float.MAX_VALUE;
    /** Swings in the current combo (1 = the right jab; even = the left punch). */
    private int combo;
    private boolean posed;
    /** Gesture montages blend in and out over these, seconds. */
    static final float GESTURE_BLEND_IN = 0.15f;
    static final float GESTURE_BLEND_OUT = 0.25f;
    /** Per {@link PlayerGesture} (ordinal): its montage ids for the body / first-person slots, -1 = none. */
    private final int[] gestureBodyMontage = new int[PlayerGesture.values().length];
    private final int[] gestureViewMontage = new int[PlayerGesture.values().length];
    /** The gesture this body is playing ({@link PlayerPoseInputs#gesture} as last seen). */
    private PlayerGesture gesture = PlayerGesture.NONE;
    private boolean inGait;
    private double gaitProgress;
    private float gaitPhase;

    public PlayerBodyAnimator(PlayerAnimationSet set) {
        this(set, true);
    }

    /** {@code bindClips} false: the graph over the rest pose (see {@link PlayerAnimationSet#newInstance(boolean)}). */
    public PlayerBodyAnimator(PlayerAnimationSet set, boolean bindClips) {
        this.set = set;
        this.instance = set.newInstance(bindClips);
        for (PlayerGesture g : PlayerGesture.values()) {
            gestureBodyMontage[g.ordinal()] = montage(set.castArmSlot, set.gestureClip(g, false), bindClips);
            gestureViewMontage[g.ordinal()] = montage(set.fpCastArmSlot, set.gestureClip(g, true), bindClips);
        }
        int channels = instance.morphWeights(AnimGraphInstance.VIEW_BODY, null);
        this.morphWeights = channels > 0 ? new float[channels] : null;
        appearance.setMorphWeights(morphWeights);
    }

    /** Registers {@code clip} as a montage of this body when its slot exists; its id, or -1. */
    private int montage(int slot, AnimClipDocument clip, boolean bindClips) {
        return bindClips && slot >= 0 && clip != null ? instance.addMontage(clip) : -1;
    }

    /**
     * Starts {@code next}'s montages on its rise (from the start, on both arm slots), and blends out a gesture that
     * ends before its clips do (one that ran to its end has already left the slot).
     */
    private void gesture(PlayerGesture next) {
        if (next == null) next = PlayerGesture.NONE;
        if (next == gesture) return;
        gesture = next;
        playGesture(set.castArmSlot, gestureBodyMontage[next.ordinal()], next.loops());
        playGesture(set.fpCastArmSlot, gestureViewMontage[next.ordinal()], next.loops());
    }

    /** A clip without section notifies is one section of this name (anim_graph.h). */
    private static final String MONTAGE_DEFAULT_SECTION = "default";

    private void playGesture(int slot, int montage, boolean loops) {
        if (slot < 0) return;
        if (montage >= 0) {
            instance.playMontage(slot, montage, 1f, GESTURE_BLEND_IN, GESTURE_BLEND_OUT, null);
            // A looping gesture (a channel's hold) links its section to itself: it never reaches its end, so it never
            // blends out on its own - the next gesture (or NONE) takes the slot.
            if (loops) instance.setMontageNext(slot, MONTAGE_DEFAULT_SECTION, MONTAGE_DEFAULT_SECTION);
        } else if (instance.montageStatus(slot).montage() >= 0) {
            instance.stopMontage(slot, GESTURE_BLEND_OUT);
        }
    }

    /** The player character's body. */
    public static PlayerBodyAnimator player() {
        return new PlayerBodyAnimator(PlayerAnimationSet.player());
    }

    /** Update interval for a body {@code distanceSq} blocks² from the camera: 1 near, up to 4 far. */
    public static int intervalFor(double distanceSq) {
        if (distanceSq <= 32.0 * 32.0) return 1;
        if (distanceSq <= 64.0 * 64.0) return 2;
        if (distanceSq <= 128.0 * 128.0) return 3;
        return 4;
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
        boolean validDt = Float.isFinite(dt) && dt > 0f;
        if (validDt) pendingDt += dt;
        if (validDt && sinceStart < Float.MAX_VALUE) sinceStart += dt;
        boolean started = in.attacking && (!lastAttacking || in.swingParity != lastParity);
        lastAttacking = in.attacking;
        lastParity = in.swingParity;
        if (started) {
            if (in.action == com.stonebreak.network.packet.player.PlayerStateFlags.ACTION_SWING) {
                combo = sinceStart <= COMBO_SECONDS && combo > 0 ? combo + 1 : 1;
            }
            sinceStart = 0f;
        }
        // One punch per swing: past PUNCH_SECONDS a long swing reads as over (the loop lets go before its left punch).
        boolean attacking = in.attacking && sinceStart < PUNCH_SECONDS;
        attackLatch |= attacking;
        if (attacking) {
            holdLeft = ACTION_HOLD_SECONDS;
        } else if (Float.isFinite(dt) && dt > 0f) {
            holdLeft = Math.max(0f, holdLeft - dt);
        }
        float cycle = in.action == com.stonebreak.network.packet.player.PlayerStateFlags.ACTION_SWING
                ? set.heldSwingSeconds(in.heldKind) : 0f;
        if (heldLoop && (cycle <= 0f || in.heldKind != heldLoopKind)) {
            heldLoop = false;
        } else if (heldLoop && validDt) {
            heldLoopClock += dt;
        }
        if (!heldLoop && attacking && cycle > 0f) {
            heldLoop = true;
            heldLoopKind = in.heldKind;
            heldLoopClock = 0f;
        }
        if (heldLoop) {
            if (attacking || holdLeft > 0f) {
                heldLoopReleaseAt = -1f;
            } else if (heldLoopReleaseAt < 0f) {
                heldLoopReleaseAt = (float) Math.ceil(heldLoopClock / cycle - 1e-4) * cycle;
            }
            if (heldLoopReleaseAt >= 0f && heldLoopClock >= heldLoopReleaseAt - 1e-4f) {
                heldLoop = false;
                heldLoopReleaseAt = -1f;
            }
        }
        holdLatch |= attacking || holdLeft > 0f || heldLoop;
        gesture(in.gesture);
        if (posed && ++framesSince < Math.max(1, interval)) return false;
        evaluate(in, events);
        return true;
    }

    private void evaluate(PlayerPoseInputs in, Events events) {
        AnimGraphInstance g = instance;
        if (set.speed >= 0) g.setFloat(set.speed, in.speed);
        if (set.grounded >= 0) g.setBool(set.grounded, in.grounded);
        if (set.inWater >= 0) g.setBool(set.inWater, in.inWater);
        if (set.seated >= 0) g.setBool(set.seated, in.seated);
        if (set.sleeping >= 0) g.setBool(set.sleeping, in.sleeping);
        if (set.flying >= 0) g.setBool(set.flying, in.flying);
        if (set.crouched >= 0) g.setBool(set.crouched, in.crouched);
        if (set.attacking >= 0) g.setBool(set.attacking, attackLatch);
        if (set.action >= 0) g.setInt(set.action, in.action);
        // asleep: no hold pose over the folded hands
        if (set.heldKind >= 0) g.setInt(set.heldKind, in.sleeping ? 0 : in.heldKind);
        if (set.bowDraw >= 0) g.setFloat(set.bowDraw, in.bowDraw);
        if (set.gaitRate >= 0) g.setFloat(set.gaitRate, in.gaitRate);
        if (set.firstPerson >= 0) g.setFloat(set.firstPerson, in.firstPerson);
        if (set.actionHold >= 0) g.setBool(set.actionHold, holdLatch);
        if (set.punchLeft >= 0) g.setBool(set.punchLeft, combo > 0 && combo % 2 == 0);
        aimHead(g, in);
        g.evaluate(pendingDt, null, palette);
        if (morphWeights != null) g.morphWeights(AnimGraphInstance.VIEW_BODY, morphWeights);
        pendingDt = 0f;
        framesSince = 0;
        attackLatch = false;
        holdLatch = false;
        posed = true;

        boolean feet = in.grounded && !in.inWater;
        boolean contact = gaitContact();
        if (set.footstepNotifies()) contact = false;
        int notifies = g.notifyCount();
        for (int i = 0; i < notifies; i++) {
            AnimGraphInstance.Notify n = g.notifyAt(i);
            if (n.phase() == NOTIFY_END) continue;  // a point, or a state notify's begin (its end is not an event)
            if (PlayerAnimationSet.FOOTSTEP.equals(n.name())) {
                contact |= set.footstepNotifies();
            } else {
                events.event(n.name());
            }
        }
        if (contact && feet) events.footstep();
    }

    /**
     * Points the graph's {@link PlayerAnimationSet#LOOK_AT} target (#460) {@link #LOOK_DISTANCE} model units from the
     * head along the look: {@code Ry(headYaw) Rx(headPitch)} applied to the model's forward axis - the turn the old
     * head extra pre-rotated the head by (the player character faces -Z). The graph's aim modifier turns the head
     * there and applies the look limits. The origin is the head as last posed (its rest position before the first
     * pose); at this distance the frame's lag of the origin moves the look by well under 0.01 degrees.
     */
    private void aimHead(AnimGraphInstance g, PlayerPoseInputs in) {
        if (set.lookAt < 0) return;
        double pitch = Math.toRadians(in.headPitch);
        float cp = (float) Math.cos(pitch);
        Vector3f forward = com.openmason.engine.model.ModelFacing.forward(in.headYaw, lookDir);
        float dx = forward.x * cp;
        float dy = (float) Math.sin(pitch);
        float dz = forward.z * cp;
        if (in.sleeping) {
            // lying on its back the face points up: look there, so the aim leaves the head on the pillow
            dx = 0f;
            dy = 1f;
            dz = 0f;
        }
        Vector3f head = posed && set.headJoint >= 0 ? palette.worldMatrix(set.headJoint, scratch).getTranslation(origin)
                : origin.set(set.headRest);
        g.setTarget(set.lookAt, AnimGraphInstance.TARGET_MODEL, head.x + dx * LOOK_DISTANCE, head.y + dy * LOOK_DISTANCE,
                head.z + dz * LOOK_DISTANCE);
    }

    /** Reads the gait blend: phase for the bob, one contact on entry and per half cycle (at most one per update). */
    private boolean gaitContact() {
        if (set.gaitNode < 0) return false;
        boolean active = instance.nodeDebug(set.gaitNode, node) && node[0] > 0f;
        if (!active) {
            inGait = false;
            gaitPhase = 0f;
            return false;
        }
        double progress = node[2];
        boolean contact = !inGait || Math.floor(progress * 2 + 1e-7) > Math.floor(gaitProgress * 2 + 1e-7);
        inGait = true;
        gaitProgress = progress;
        gaitPhase = (float) (progress - Math.floor(progress));
        return contact;
    }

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

    /** Gait cycle phase in [0, 1) while walking/running, else 0 (first-person bob). */
    public float gaitPhase() { return gaitPhase; }

    /** Whether the gait blend shows (walking or running). */
    public boolean inGait() { return inGait; }

    public PlayerAnimationSet set() { return set; }

    /** The graph instance (debugging, tests). */
    public AnimGraphInstance instance() { return instance; }

    @Override
    public void close() {
        instance.close();
    }
}
