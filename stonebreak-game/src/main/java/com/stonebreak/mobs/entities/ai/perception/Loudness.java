package com.stonebreak.mobs.entities.ai.perception;

import com.stonebreak.abi.MindsAbi;

/**
 * How loud things are, on the relative 0–10 scale of #321, and how far a loudness carries ({@code sbg_loud_*}).
 *
 * <p>A sound of loudness {@code L} reaches {@code L × BLOCKS_PER_LOUDNESS} blocks for a mob with
 * reference ears ({@link #REFERENCE_HEARING_RANGE}); a mob's own
 * {@link PerceptionProfile#hearingRange()} scales that, so sharp ears hear everything further off.
 * Within the radius the sound fades linearly to nothing at the edge. With reference ears the
 * movement levels reproduce the old fixed radii: walk 5 blocks, sprint 10.
 */
public final class Loudness {

    // Continuous movement (re-evaluated every perception tick)
    public static final float STEALTH = MindsAbi.SBG_LOUD_STEALTH;
    public static final float WALK = MindsAbi.SBG_LOUD_WALK;
    public static final float SPRINT = MindsAbi.SBG_LOUD_SPRINT;
    /** A dodge's scuff, for its {@code DODGE_STEALTH_NOISE_DURATION} window. */
    public static final float DODGE = MindsAbi.SBG_LOUD_DODGE;

    // One-off events (posted to a NoiseBus)
    public static final float DROP_ITEM = MindsAbi.SBG_LOUD_DROP;
    public static final float PLACE_BLOCK = MindsAbi.SBG_LOUD_PLACE;
    public static final float MELEE_ATTACK = MindsAbi.SBG_LOUD_MELEE;
    public static final float RANGED_ATTACK = MindsAbi.SBG_LOUD_SHOT;
    public static final float BREAK_BLOCK = MindsAbi.SBG_LOUD_BREAK;
    public static final float DEATH = MindsAbi.SBG_LOUD_DEATH;
    /** A kill the victim never saw coming: a body slumping, not a fight. As loud as a walk. */
    public static final float STEALTH_KILL = MindsAbi.SBG_LOUD_STEALTH_KILL;

    /** Blocks a loudness of 1 carries for reference ears. */
    public static final float BLOCKS_PER_LOUDNESS = MindsAbi.SBG_LOUD_BLOCKS;
    /** The hearing range of reference ears: how far they hear a sprint ({@link #SPRINT}). */
    public static final float REFERENCE_HEARING_RANGE = MindsAbi.SBG_LOUD_EARS;

    /** Horizontal speed (blocks/s) below which a player counts as standing still: silent. */
    public static final float STILL_SPEED = MindsAbi.SBG_LOUD_STILL;

    private Loudness() {}

    /** How far {@code loudness} carries for ears with {@code hearingRange}. */
    public static float audibleRadius(float loudness, float hearingRange) {
        return MindsAbi.sbg_loud_reach(loudness, hearingRange);
    }

    /** How strongly {@code loudness} is heard {@code distance} away: 1 at the source, 0 at the edge and beyond. */
    public static float strength(float loudness, float distance, float hearingRange) {
        return MindsAbi.sbg_loud_strength(loudness, distance, hearingRange);
    }

    /** How loud a death is: {@link #STEALTH_KILL} when the victim never knew it was hunted, else {@link #DEATH}. */
    public static float ofDeath(boolean caughtUnaware) {
        return MindsAbi.sbg_loud_death(caughtUnaware ? 1 : 0);
    }

    /**
     * A player's movement loudness: silent standing still, {@code stealthLoudness} while stealthed
     * (whatever the pace: stealth blocks sprinting), otherwise walk or sprint. A recent dodge takes
     * over when louder, even mid-stealth.
     */
    public static float ofMovement(boolean stealthed, float stealthLoudness, boolean sprinting,
                                   float horizontalSpeed, boolean dodging) {
        return MindsAbi.sbg_loud_movement(stealthed ? 1 : 0, stealthLoudness, sprinting ? 1 : 0, horizontalSpeed, dodging ? 1 : 0);
    }
}
