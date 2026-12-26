package com.stonebreak.mobs.bass;

import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.mobs.entities.ai.behavior.AiContext;
import com.stonebreak.mobs.entities.ai.behavior.Behavior;
import org.joml.Vector3d;
import org.joml.Vector3f;

/** Quiet water: the leader potters from place to place and rests between, the others keep with it. */
final class SchoolBehavior implements Behavior {

    private static final float TURN_SPEED = 110f;
    /** A follower's place is this near, in blocks, when it has reached it. */
    private static final float IN_PLACE = 0.5f;
    /** While the school rests, a follower lets its place drift this far before it moves again. */
    private static final float RESTING_SLACK = 1.2f;
    /** Extra speed per block a follower is behind its place, and the most it adds. */
    private static final float CATCH_UP = 0.8f;
    private static final float MAX_CATCH_UP = 2.5f;

    private final Bass fish;
    private final WaterRoute route = new WaterRoute();
    private boolean moving;

    SchoolBehavior(Bass fish) {
        this.fish = fish;
    }

    @Override
    public int priority() {
        return 2;
    }

    @Override
    public boolean canStart(AiContext context) {
        return fish.isSwimming();
    }

    @Override
    public void tick(AiContext context, float deltaTime) {
        BassSchool school = fish.school();
        if (school.leader() == fish) {
            moving = school.goal() != null;
            if (moving) {
                fish.motion().swimTo(school.goal(), fish.size().cruiseSpeed(), TURN_SPEED, deltaTime);
            }
        } else {
            follow(school, deltaTime);
        }
        if (!moving) {
            fish.motion().hover();
        }
    }

    private void follow(BassSchool school, float deltaTime) {
        Vector3d place = school.placeOf(fish);
        double behind = place.distance(fish.getPosition());
        boolean resting = school.goal() == null;
        moving = !resting || behind > (moving ? IN_PLACE : RESTING_SLACK);
        if (!moving) {
            return;
        }
        float leaderPace = resting ? 0f : school.leader().size().cruiseSpeed();
        if (behind > RESTING_SLACK) {
            place = fish.wayTo(place, route, deltaTime);
        } else {
            // Aiming ahead of its place, not at it, keeps it swimming with the leader once it is there.
            place.add(new Vector3f(school.leader().getForwardDirection()).mul(leaderPace));
        }
        fish.motion().swimTo(place, Math.max(0.4f, leaderPace) + Math.min(MAX_CATCH_UP, (float) Math.max(0.0, behind - IN_PLACE) * CATCH_UP),
                TURN_SPEED, deltaTime);
    }

    @Override
    public MobBehaviorState animationState() {
        return moving ? MobBehaviorState.SWIMMING : MobBehaviorState.IDLE;
    }
}
