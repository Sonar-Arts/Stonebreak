package com.stonebreak.mobs.bass;

import com.stonebreak.mobs.entities.LivingEntity.DamageSource;
import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.mobs.entities.ai.behavior.AiContext;
import com.stonebreak.mobs.entities.ai.behavior.Behavior;
import org.joml.Vector3f;

/** Out of the water: it flops about, and before long it suffocates. */
final class StrandedBehavior implements Behavior {

    private static final float FLOP_INTERVAL = 0.7f;
    private static final float FLOP_UP = 6f;
    private static final float FLOP_ASIDE = 2.5f;
    /** How long it lasts before the air starts to kill it. */
    private static final float BREATH_SECONDS = 10f;
    private static final float SUFFOCATION_INTERVAL = 1f;
    private static final float SUFFOCATION_DAMAGE = 1f;

    private final Bass fish;
    private float flopTimer;
    private float breath;

    StrandedBehavior(Bass fish) {
        this.fish = fish;
    }

    @Override
    public int priority() {
        return 0;
    }

    @Override
    public boolean canStart(AiContext context) {
        return !fish.isSwimming();
    }

    @Override
    public void start(AiContext context) {
        flopTimer = 0f;
        breath = BREATH_SECONDS;
    }

    @Override
    public void tick(AiContext context, float deltaTime) {
        flopTimer -= deltaTime;
        if (fish.isOnGround()) {
            Vector3f lying = new Vector3f(0f, fish.getVelocity().y, 0f);
            if (flopTimer <= 0f && !fish.isRooted()) {
                flopTimer = FLOP_INTERVAL;
                lying.set(context.randomBetween(-FLOP_ASIDE, FLOP_ASIDE), FLOP_UP,
                        context.randomBetween(-FLOP_ASIDE, FLOP_ASIDE));
                fish.setOnGround(false);
            }
            fish.setVelocity(lying);
        }
        breath -= deltaTime;
        if (breath <= 0f) {
            breath = SUFFOCATION_INTERVAL;
            fish.damage(SUFFOCATION_DAMAGE, DamageSource.DROWNING);
        }
    }

    @Override
    public MobBehaviorState animationState() {
        return MobBehaviorState.SWIMMING;
    }
}
