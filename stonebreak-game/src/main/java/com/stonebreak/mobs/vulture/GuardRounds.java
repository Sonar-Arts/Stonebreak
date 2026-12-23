package com.stonebreak.mobs.vulture;

import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.ai.behavior.AiContext;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

/**
 * A vulture's rounds of its nest on foot: it hops from the middle to an edge and on to another, stopping
 * a few seconds at each to look about. It keeps to the nest's sides, between the chicks in its corners.
 */
final class GuardRounds {

    /** The spots it walks between, as steps from the middle of the nest in units of its reach. */
    private static final int[][] SPOTS = {{0, 0}, {1, 0}, {0, 1}, {-1, 0}, {0, -1}};
    /** Near enough to a spot to stop there. */
    private static final double THERE = 0.15;
    /** Not there after this long (a chick or a lump in the way): it stops where it is. */
    private static final float GIVE_UP_SECONDS = 5f;

    private final LivingEntity bird;
    private final Vector3d target = new Vector3d();
    private final Vector3f heading = new Vector3f();
    private int spot;
    private boolean walking;
    private float pauseFor;
    private float walkedFor;

    GuardRounds(LivingEntity bird) {
        this.bird = bird;
    }

    /** Whether it is stepping out rather than standing. */
    boolean walking() {
        return walking;
    }

    /** It stops where it is and starts its rounds afresh with a pause. */
    void halt(AiContext context) {
        walking = false;
        pauseFor = context.randomBetween(VultureTuning.PATROL_PAUSE_MIN, VultureTuning.PATROL_PAUSE_MAX);
        context.steering().stopMoving();
    }

    /** One tick of its rounds of the nest whose middle it stands on at {@code perch}. */
    void walk(AiContext context, Vector3dc perch, float deltaTime) {
        if (!walking) {
            context.steering().stopMoving();
            pauseFor -= deltaTime;
            if (pauseFor > 0f) {
                return;
            }
            spot = (spot + 1 + context.random().nextInt(SPOTS.length - 1)) % SPOTS.length; // anywhere but here
            walking = true;
            walkedFor = 0f;
        }
        target.set(perch).add(SPOTS[spot][0] * VultureTuning.PATROL_REACH, 0.0,
                SPOTS[spot][1] * VultureTuning.PATROL_REACH);
        heading.set((float) (target.x - bird.getX()), 0f, (float) (target.z - bird.getZ()));
        walkedFor += deltaTime;
        if (heading.length() <= THERE || walkedFor >= GIVE_UP_SECONDS) {
            halt(context);
            return;
        }
        float pace = VultureTuning.PATROL_SPEED / Math.max(bird.getMoveSpeed(), 1e-3f);
        context.steering().steerAlong(heading.normalize(), pace, deltaTime, false);
    }
}
