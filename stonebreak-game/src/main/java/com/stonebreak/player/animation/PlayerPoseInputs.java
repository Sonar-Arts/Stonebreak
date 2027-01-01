package com.stonebreak.player.animation;

import com.stonebreak.abi.FiguresAbi;
import com.stonebreak.abi.FiguresAbi.sbg_pose_inputs;
import com.stonebreak.network.packet.player.PlayerStateFlags;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * The player graph's inputs for one body this frame (#457). ONE source for every player-shaped body: the local player
 * builds the same {@link PlayerStateFlags} it replicates ({@code Player.stateFlags()}), a remote player or decoy has
 * them from the network; the horizontal speed is the local velocity or the replicated displacement. Same inputs, same
 * graph, same pose.
 */
public final class PlayerPoseInputs {

    /** Horizontal speed, blocks per second. */
    public float speed;
    public boolean grounded = true;
    /** Body touching water ({@code PARTIALLY_IN_WATER}, or eyes under: {@code SWIMMING}). */
    public boolean inWater;
    public boolean seated;
    /**
     * Asleep in a bed (the graph's {@code sleep} state, clip slot {@code sleeping}): the body lies in the bed whose
     * cell it stands in, empty-handed, its head left as the clip poses it. Not part of {@link #set}: the owner of the
     * inputs sets it each frame ({@code Sleepers}).
     */
    public boolean sleeping;
    /**
     * The arm gesture playing (a cast's wind-up, {@link PlayerGesture}): its montages start on its rise. Not part of
     * {@link #set}: the owner sets it each frame (the local player's spells, a remote player's replicated byte).
     */
    public PlayerGesture gesture = PlayerGesture.NONE;
    /** Flying ({@code FLYING}, #462): the body hovers (graph state {@code fly}, clip slot {@code floating}). */
    public boolean flying;
    /** Sneaking: stealth is the sneak mechanic ({@code STEALTHED}). */
    public boolean crouched;
    public boolean attacking;
    /** Parity of the swings started so far ({@code SWING}): a flip is a new swing even while {@link #attacking} stays set. */
    public boolean swingParity;
    /** What the current attacking action is ({@code PlayerStateFlags.ACTION_*}, #458). */
    public int action;
    /** What the hand holds ({@code HeldKind.graphValue()}, #458). */
    public int heldKind;
    /** Bow draw 0..1 (#458; 0 = not drawing). */
    public float bowDraw;
    /**
     * Head look relative to the body, degrees (#460): yaw about the body's up axis, then pitch; the graph's look
     * target is placed along it and the graph's limits clamp it.
     */
    public float headYaw;
    public float headPitch;
    /**
     * Weight of the graph's first-person view layer (#462): 1 while the owner sees the body in first person. It shapes
     * only the first-person view ({@code composeView(VIEW_FIRST_PERSON)}), never the body pose.
     */
    public float firstPerson;
    /** Play rate of the gait clips (#460); 1 = as authored (the player). */
    public float gaitRate = 1f;

    /** The same for libstonebreak ({@code sbg_pose_inputs}), as of the last {@link #write}. */
    private final MemorySegment inputs = sbg_pose_inputs.allocate(Arena.ofAuto());

    /** Sets every input from replicated-style state. Returns this. */
    public PlayerPoseInputs set(short flags, float horizontalSpeed, boolean seated, float headYaw, float headPitch) {
        FiguresAbi.sbg_pose_of_state(flags & 0xFFFF, horizontalSpeed, seated ? 1 : 0, headYaw, headPitch, inputs);
        this.speed = sbg_pose_inputs.get_speed(inputs);
        this.grounded = sbg_pose_inputs.get_grounded(inputs) != 0;
        this.inWater = sbg_pose_inputs.get_in_water(inputs) != 0;
        this.seated = seated;
        this.flying = sbg_pose_inputs.get_flying(inputs) != 0;
        this.crouched = sbg_pose_inputs.get_crouched(inputs) != 0;
        this.attacking = sbg_pose_inputs.get_attacking(inputs) != 0;
        this.swingParity = sbg_pose_inputs.get_swing_parity(inputs) != 0;
        this.action = sbg_pose_inputs.get_action(inputs);
        this.headYaw = headYaw;
        this.headPitch = headPitch;
        return this;
    }

    /** Sets what the hand holds and how far a bow is drawn (#458). Returns this. */
    public PlayerPoseInputs held(int heldKind, float bowDraw) {
        this.heldKind = heldKind;
        this.bowDraw = Float.isFinite(bowDraw) ? Math.clamp(bowDraw, 0f, 1f) : 0f;
        return this;
    }

    /** The fields as they are now, as an {@code sbg_pose_inputs*}. */
    MemorySegment write() {
        sbg_pose_inputs.set_speed(inputs, speed);
        sbg_pose_inputs.set_head_yaw(inputs, headYaw);
        sbg_pose_inputs.set_head_pitch(inputs, headPitch);
        sbg_pose_inputs.set_bow_draw(inputs, bowDraw);
        sbg_pose_inputs.set_first_person(inputs, firstPerson);
        sbg_pose_inputs.set_gait_rate(inputs, gaitRate);
        sbg_pose_inputs.set_grounded(inputs, grounded ? 1 : 0);
        sbg_pose_inputs.set_in_water(inputs, inWater ? 1 : 0);
        sbg_pose_inputs.set_seated(inputs, seated ? 1 : 0);
        sbg_pose_inputs.set_sleeping(inputs, sleeping ? 1 : 0);
        sbg_pose_inputs.set_flying(inputs, flying ? 1 : 0);
        sbg_pose_inputs.set_crouched(inputs, crouched ? 1 : 0);
        sbg_pose_inputs.set_attacking(inputs, attacking ? 1 : 0);
        sbg_pose_inputs.set_swing_parity(inputs, swingParity ? 1 : 0);
        sbg_pose_inputs.set_action(inputs, action);
        sbg_pose_inputs.set_held_kind(inputs, heldKind);
        sbg_pose_inputs.set_gesture(inputs, gesture == null ? 0 : gesture.ordinal());
        return inputs;
    }

    /** A standing body looking ahead, empty-handed (UI previews). Returns this. */
    public PlayerPoseInputs standing() {
        return set((short) 0, 0f, false, 0f, 0f).held(0, 0f);
    }
}
