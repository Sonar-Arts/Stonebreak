package com.stonebreak.mobs.bass;

import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.mobs.entities.ai.behavior.AiContext;
import com.stonebreak.mobs.entities.ai.behavior.Behavior;
import org.joml.Vector3d;

/**
 * Away from whatever disturbed the water, the leader finding the way and the rest close after it, until it
 * is quiet again.
 */
final class BoltBehavior implements Behavior {

    private static final float TURN_SPEED = 540f;
    /** The most a straggler adds to the school's pace, and how many blocks behind it does. */
    private static final float SPURT = 0.2f;
    private static final float SPURT_DISTANCE = 4f;
    /** A follower this near the leader swims on beside it. */
    private static final float ABREAST = 1.2f;

    private final Bass fish;
    private final WaterRoute route = new WaterRoute();

    BoltBehavior(Bass fish) {
        this.fish = fish;
    }

    @Override
    public int priority() {
        return 1;
    }

    @Override
    public boolean canStart(AiContext context) {
        return fish.isSwimming() && fish.school().alarmed();
    }

    @Override
    public void start(AiContext context) {
        route.forget();
    }

    @Override
    public void tick(AiContext context, float deltaTime) {
        BassSchool school = fish.school();
        Bass leader = school.leader();
        if (leader == fish) {
            Vector3d wayOut = route.awayFrom(fish, school.threat(), deltaTime);
            if (wayOut != null) {
                fish.motion().swimTo(wayOut, school.boltSpeed(), TURN_SPEED, deltaTime);
            } else {
                fish.motion().hover(); // cornered, or far enough
            }
            return;
        }
        float behind = (float) leader.getPosition().distance(fish.getPosition());
        float speed = school.boltSpeed() * (1f + SPURT * Math.min(1f, behind / SPURT_DISTANCE));
        if (behind < ABREAST && leader.isMoving()) {
            fish.motion().swimAlong(leader.getForwardDirection(), speed, TURN_SPEED, deltaTime);
        } else if (behind < ABREAST) {
            fish.motion().hover();
        } else {
            fish.motion().swimTo(fish.wayTo(leader.getPosition(), route, deltaTime), speed, TURN_SPEED, deltaTime);
        }
    }

    @Override
    public void onDamaged(AiContext context, float damage) {
        if (fish.isSwimming()) {
            fish.school().alarm(context.attacker() != null ? context.attacker() : fish.getPosition());
        }
    }

    @Override
    public MobBehaviorState animationState() {
        return MobBehaviorState.SWIMMING;
    }
}
