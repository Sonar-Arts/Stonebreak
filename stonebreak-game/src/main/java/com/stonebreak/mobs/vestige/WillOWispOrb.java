package com.stonebreak.mobs.vestige;

import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.ThingsAbi;
import com.stonebreak.gameplay.DamageDice;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.FireBolt;
import com.stonebreak.mobs.entities.ai.behavior.PlayerLocator;
import com.stonebreak.world.World;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * The Vestige's will-o'-wisp: a slow ball of cold blue fire that bends after the player it was thrown
 * at for its first few seconds, then flies straight on. Slow enough to sidestep, and it leaves its
 * victim burning briefly. It only hurts players — a vestige's fire passes through the forest's other
 * creatures, and through leaves, which a Vestige sees through as well.
 */
public final class WillOWispOrb extends FireBolt {

    /** Blocks per second: about a sprint, so a player who moves sideways gets out of its way. */
    static final float SPEED = 8.0f;
    /** Seconds it keeps bending toward its victim before it commits to a straight line. */
    static final float HOMING_SECONDS = 3.0f;
    /** How fast it can bend, degrees per second — a curve, never a hairpin. */
    static final float TURN_RATE_DEG = 70.0f;
    static final float MAX_AGE = 6.0f;
    static final float HIT_RADIUS = 0.45f;

    /** A shadow or a stray orb: flies straight, hurts nobody in particular. */
    public WillOWispOrb(World world, Vector3dc position, Vector3f direction) {
        this(world, position, direction, PlayerLocator.NEAREST, DamageDice.flat(0f), 0f, 0f);
    }

    public WillOWispOrb(World world, Vector3dc position, Vector3f direction, int victimId,
                        DamageDice dice, float burnSeconds, float burnDps) {
        super(world, position, direction, new Nature(SPEED, MAX_AGE, dice, true,
            new Homing(victimId, HOMING_SECONDS, TURN_RATE_DEG, HIT_RADIUS, burnSeconds, burnDps)));
    }

    /** Rotates unit {@code dir} toward unit {@code goal} by at most {@code maxRadians}. */
    static void turnToward(Vector3f dir, Vector3f goal, float maxRadians) {
        try (Scratch s = Scratch.open()) {
            MemorySegment way = s.floats(dir.x, dir.y, dir.z);
            ThingsAbi.sbg_turn_toward(way, s.floats(goal.x, goal.y, goal.z), maxRadians);
            dir.set(way.getAtIndex(ValueLayout.JAVA_FLOAT, 0), way.getAtIndex(ValueLayout.JAVA_FLOAT, 1), way.getAtIndex(ValueLayout.JAVA_FLOAT, 2));
        }
    }

    @Override
    public Palette palette() {
        return Palette.VESTIGE;
    }

    @Override
    public EntityType getType() {
        return EntityType.VESTIGE_ORB;
    }
}
