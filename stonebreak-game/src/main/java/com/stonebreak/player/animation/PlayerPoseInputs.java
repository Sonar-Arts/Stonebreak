package com.stonebreak.player.animation;

import com.stonebreak.network.packet.player.PlayerStateFlags;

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
    /** Flying ({@code FLYING}, #462): the body hovers (graph state {@code fly}, clip slot {@code floating}). */
    public boolean flying;
    /** Sneaking: stealth is the sneak mechanic ({@code STEALTHED}). */
    public boolean crouched;
    public boolean attacking;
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
    /**
     * How long the first-person swing loop keeps playing after a swing ends (seconds): a held attack / mining run restarts
     * its swing timer, and the one-frame gap between two swings must not drop the loop back to its right jab (0.08 s
     * covers a frame down to ~12 fps). Short enough that a single press (0.25 s) has let go and blended back to idle
     * (0.12 s) by 0.45 s, before the loop's second punch comes into view (0.46 s).
     */
    public static final float ACTION_HOLD_SECONDS = 0.08f;

    /**
     * True while the swing loop should keep playing: attacking, or within {@link #ACTION_HOLD_SECONDS} of the
     * last swing (repeated swings end and restart the attack timer; the first-person loop alternates fists across
     * them instead of restarting on the right jab). Local body only.
     */
    public boolean actionHold;
    /** Play rate of the gait clips (#460); 1 = as authored (the player). */
    public float gaitRate = 1f;

    /** Sets every input from replicated-style state. Returns this. */
    public PlayerPoseInputs set(short flags, float horizontalSpeed, boolean seated, float headYaw, float headPitch) {
        this.speed = Float.isFinite(horizontalSpeed) ? Math.max(0f, horizontalSpeed) : 0f;
        this.grounded = !PlayerStateFlags.has(flags, PlayerStateFlags.AIRBORNE);
        this.inWater = PlayerStateFlags.has(flags, PlayerStateFlags.PARTIALLY_IN_WATER)
                || PlayerStateFlags.has(flags, PlayerStateFlags.SWIMMING);
        this.seated = seated;
        this.flying = PlayerStateFlags.has(flags, PlayerStateFlags.FLYING);
        this.crouched = PlayerStateFlags.has(flags, PlayerStateFlags.STEALTHED);
        this.attacking = PlayerStateFlags.has(flags, PlayerStateFlags.ATTACKING);
        this.action = PlayerStateFlags.action(flags);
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

    /** A standing body looking ahead, empty-handed (UI previews). Returns this. */
    public PlayerPoseInputs standing() {
        return set((short) 0, 0f, false, 0f, 0f).held(0, 0f);
    }
}
