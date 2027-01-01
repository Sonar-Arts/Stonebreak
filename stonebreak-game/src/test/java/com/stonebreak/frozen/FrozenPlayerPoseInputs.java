package com.stonebreak.frozen;

import com.stonebreak.network.packet.player.PlayerStateFlags;

/**
 * The player graph's inputs for one body this frame (#457). ONE source for every player-shaped body: the local player
 * builds the same {@link PlayerStateFlags} it replicates ({@code Player.stateFlags()}), a remote player or decoy has
 * them from the network; the horizontal speed is the local velocity or the replicated displacement. Same inputs, same
 * graph, same pose.
 */
public final class FrozenPlayerPoseInputs {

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
     * The arm gesture playing (a cast's wind-up, {@link FrozenPlayerGesture}): its montages start on its rise. Not part of
     * {@link #set}: the owner sets it each frame (the local player's spells, a remote player's replicated byte).
     */
    public FrozenPlayerGesture gesture = FrozenPlayerGesture.NONE;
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

    /** Sets every input from replicated-style state. Returns this. */
    public FrozenPlayerPoseInputs set(short flags, float horizontalSpeed, boolean seated, float headYaw, float headPitch) {
        this.speed = Float.isFinite(horizontalSpeed) ? Math.max(0f, horizontalSpeed) : 0f;
        this.grounded = !PlayerStateFlags.has(flags, PlayerStateFlags.AIRBORNE);
        this.inWater = PlayerStateFlags.has(flags, PlayerStateFlags.PARTIALLY_IN_WATER)
                || PlayerStateFlags.has(flags, PlayerStateFlags.SWIMMING);
        this.seated = seated;
        this.flying = PlayerStateFlags.has(flags, PlayerStateFlags.FLYING);
        this.crouched = PlayerStateFlags.has(flags, PlayerStateFlags.STEALTHED);
        this.attacking = PlayerStateFlags.has(flags, PlayerStateFlags.ATTACKING);
        this.swingParity = PlayerStateFlags.has(flags, PlayerStateFlags.SWING);
        this.action = PlayerStateFlags.action(flags);
        this.headYaw = headYaw;
        this.headPitch = headPitch;
        return this;
    }

    /** Sets what the hand holds and how far a bow is drawn (#458). Returns this. */
    public FrozenPlayerPoseInputs held(int heldKind, float bowDraw) {
        this.heldKind = heldKind;
        this.bowDraw = Float.isFinite(bowDraw) ? Math.clamp(bowDraw, 0f, 1f) : 0f;
        return this;
    }

    /** A standing body looking ahead, empty-handed (UI previews). Returns this. */
    public FrozenPlayerPoseInputs standing() {
        return set((short) 0, 0f, false, 0f, 0f).held(0, 0f);
    }
}
