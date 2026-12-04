package com.stonebreak.mobs.goblin.behavior;

import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.mobs.entities.ai.behavior.AiContext;
import com.stonebreak.mobs.entities.ai.behavior.Behavior;
import com.stonebreak.mobs.entities.ai.nav.ReachWatch;
import com.stonebreak.mobs.goblin.Goblin;
import com.stonebreak.mobs.goblin.pack.GoblinPack;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.EnumSet;

/**
 * A band that gave up on its camp for want of food (GoblinPack#migrate) treks off before it looks
 * for a new site — and a campless band that found nowhere scouts on to fresh ground the same way
 * (GoblinPack#scouting): its leader walks toward the trek's end, the rest follow (FollowLeaderBehavior).
 * The trek is over when it gets there, when its routes say it cannot ({@link ReachWatch}), or when
 * it gets no nearer for {@link #STALL_SECONDS}; the pack then searches round where it stands.
 */
public final class MigrateBehavior implements Behavior {

    public static final int PRIORITY = 49;

    /** Close enough to the trek's end. */
    static final float ARRIVE = 6.0f;
    /** Seconds without getting a block nearer before the trek ends where it is. */
    static final float STALL_SECONDS = 20.0f;
    private static final float SPEED = 1.0f;

    private final Goblin goblin;
    private final ReachWatch reach = new ReachWatch();
    private final Vector3d goal = new Vector3d();
    private float best;
    private float stall;

    public MigrateBehavior(Goblin goblin) {
        this.goblin = goblin;
    }

    @Override
    public int priority() {
        return PRIORITY;
    }

    @Override
    public EnumSet<Flag> flags() {
        return EnumSet.of(Flag.MOVE);
    }

    @Override
    public boolean canStart(AiContext context) {
        GoblinPack pack = goblin.pack();
        return pack.camp() == null && pack.trek() != null && pack.isLeader(goblin)
                && pack.task() != GoblinPack.Task.RAID;
    }

    @Override
    public void start(AiContext context) {
        reach.reset();
        best = Float.MAX_VALUE;
        stall = 0.0f;
    }

    @Override
    public void tick(AiContext context, float deltaTime) {
        GoblinPack pack = goblin.pack();
        Vector3dc trek = pack.trek();
        if (trek == null) {
            return;
        }
        goal.set(trek);
        float distance = context.distanceTo(goal);
        if (distance <= ARRIVE) {
            pack.trekDone();
            context.nav().stop();
            return;
        }
        if (distance < best - 1.0f) {
            best = distance;
            stall = 0.0f;
        } else {
            stall += deltaTime;
        }
        context.nav().moveTo(goal, ARRIVE * 0.5f, SPEED);
        if (stall > STALL_SECONDS || reach.outOfReach(context.nav(), distance)) {
            pack.trekDone(); // as far as it goes: settle round here
            context.nav().stop();
        }
    }

    @Override
    public void stop(AiContext context) {
        context.nav().stop();
    }

    @Override
    public MobBehaviorState animationState() {
        return MobBehaviorState.WANDERING;
    }

    @Override
    public String debugName() {
        return goblin.pack().scouting() ? "Scout" : "Migrate";
    }
}
